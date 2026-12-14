package com.marianciuc.nexifly.billing.ksef;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefRejectedException;
import com.marianciuc.nexifly.billing.ksef.KsefSettingsService.KsefCredentials;
import com.marianciuc.nexifly.billing.ksef.http.KsefCrypto;
import com.marianciuc.nexifly.commons.time.NexlifyTime;

/**
 * In-process KSeF for {@code billing.ksef.mode=fake} (local stand, E2E, tests): nothing leaves the machine, nothing
 * sleeps, nothing is refused. Every document is accepted on the first status call with
 * {@code ksefNumber = {sellerNip}-{yyyyMMdd}-{first 12 hex of SHA-256(xml), upper case}-{check}}: the seller is
 * {@code Podmiot1/DaneIdentyfikacyjne/NIP} of the document (the context NIP when it has none), the date the Polish
 * calendar day of the send, and {@code check} = two upper-case hex digits of CRC-8 (polynomial 0x07, initial value 0)
 * over the preceding 32 characters — a stable function of them, not a claim about KSeF's own check digits. The same
 * document on the same day gets the same number. The UPO is a small {@code <UPO fake="true">} naming the number, the
 * document hash and the session.
 *
 * <p>The invoice reference carries the number ({@code FAKE-EE-<number>}), so statuses survive a restart; the full
 * hash for the UPO is kept in memory, and after a restart the UPO names the 12-hex prefix instead.
 */
public class FakeKsefGateway implements KsefGateway {

    static final String REF_PREFIX = "FAKE-EE-";
    private static final Instant FAR_FUTURE = Instant.parse("2999-12-31T23:59:59Z");
    private static final Pattern NUMBER = Pattern.compile("\\d{10}-\\d{8}-[0-9A-F]{12}-[0-9A-F]{2}");
    private static final Pattern NIP = Pattern.compile("\\d{10}");
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;
    private static final XMLInputFactory XML = secureXmlInputFactory();

    private final Clock clock;
    private final KsefCrypto crypto = new KsefCrypto();
    private final AtomicLong sessions = new AtomicLong();
    private final Map<String, String> hashes = new ConcurrentHashMap<>(); // ksefNumber → SHA-256 Base64

    public FakeKsefGateway(Clock clock) {
        this.clock = clock;
    }

    @Override
    public AccessToken authenticate(KsefCredentials credentials) {
        String nip = credentials == null ? null : credentials.contextNip();
        return new AccessToken("fake-access:" + (nip == null ? "" : nip), FAR_FUTURE, "fake-refresh");
    }

    @Override
    public AccessToken refresh(AccessToken token) {
        return token;
    }

    @Override
    public OnlineSession openSession(AccessToken token) {
        String reference = "FAKE-SO-" + LocalDate.now(clock.withZone(NexlifyTime.ZONE)).format(DAY) + "-"
                + String.format("%010d", sessions.incrementAndGet());
        return new OnlineSession(reference, crypto.newAesKey(), crypto.iv());
    }

    @Override
    public String sendInvoice(AccessToken token, OnlineSession session, byte[] xml) {
        byte[] document = xml == null ? new byte[0] : xml;
        byte[] digest = sha256(document);
        String seller = sellerNip(document);
        if (seller == null) {
            seller = contextNip(token);
        }
        String head = seller + "-" + LocalDate.now(clock.withZone(NexlifyTime.ZONE)).format(DAY) + "-"
                + HexFormat.of().withUpperCase().formatHex(digest).substring(0, 12);
        String number = head + "-" + checkSuffix(head);
        hashes.put(number, Base64.getEncoder().encodeToString(digest));
        return REF_PREFIX + number;
    }

    @Override
    public void closeSession(AccessToken token, String sessionRef) {
        // nothing to close
    }

    @Override
    public InvoiceStatus status(AccessToken token, String sessionRef, String invoiceRef) {
        if (invoiceRef == null || !invoiceRef.startsWith(REF_PREFIX)
                || !NUMBER.matcher(invoiceRef.substring(REF_PREFIX.length())).matches()) {
            throw new KsefRejectedException("KSEF_HTTP_404", 404, "Unknown invoice reference");
        }
        return new InvoiceStatus(InvoiceStatus.ACCEPTED, "Sukces", invoiceRef.substring(REF_PREFIX.length()), null,
                null);
    }

    @Override
    public Optional<byte[]> upo(AccessToken token, String sessionRef, String ksefNumber) {
        if (ksefNumber == null || !NUMBER.matcher(ksefNumber).matches()) {
            return Optional.empty();
        }
        String hash = hashes.getOrDefault(ksefNumber, ksefNumber.substring(20, 32));
        String upo = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<UPO fake=\"true\">"
                + "<NumerReferencyjnySesji>" + escape(sessionRef) + "</NumerReferencyjnySesji>"
                + "<NumerKSeFDokumentu>" + ksefNumber + "</NumerKSeFDokumentu>"
                + "<SkrotDokumentu>" + hash + "</SkrotDokumentu></UPO>\n";
        return Optional.of(upo.getBytes(StandardCharsets.UTF_8));
    }

    /** CRC-8 (polynomial 0x07, init 0) of the text as two upper-case hex digits. */
    static String checkSuffix(String head) {
        int crc = 0;
        for (byte b : head.getBytes(StandardCharsets.US_ASCII)) {
            crc ^= b & 0xFF;
            for (int i = 0; i < 8; i++) {
                crc = (crc & 0x80) != 0 ? ((crc << 1) ^ 0x07) & 0xFF : (crc << 1) & 0xFF;
            }
        }
        return String.format("%02X", crc);
    }

    /** {@code Podmiot1/DaneIdentyfikacyjne/NIP} of an FA(3) document; null when absent or the bytes are not XML. */
    static String sellerNip(byte[] xml) {
        XMLStreamReader reader = null;
        try {
            reader = XML.createXMLStreamReader(new ByteArrayInputStream(xml));
            boolean inSeller = false;
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String name = reader.getLocalName();
                    if ("Podmiot1".equals(name)) {
                        inSeller = true;
                    } else if (inSeller && "NIP".equals(name)) {
                        String nip = reader.getElementText().trim();
                        return NIP.matcher(nip).matches() ? nip : null;
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT && "Podmiot1".equals(reader.getLocalName())) {
                    return null;
                }
            }
            return null;
        } catch (XMLStreamException | RuntimeException e) {
            return null;
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (XMLStreamException ignored) {
                    // nothing held
                }
            }
        }
    }

    private static String contextNip(AccessToken token) {
        String t = token == null || token.token() == null ? "" : token.token();
        String nip = t.startsWith("fake-access:") ? t.substring("fake-access:".length()) : "";
        return NIP.matcher(nip).matches() ? nip : "0000000000";
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static XMLInputFactory secureXmlInputFactory() {
        XMLInputFactory f = XMLInputFactory.newInstance();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        f.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        return f;
    }
}
