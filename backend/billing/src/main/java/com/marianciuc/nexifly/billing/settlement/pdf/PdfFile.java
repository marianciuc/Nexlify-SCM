package com.marianciuc.nexifly.billing.settlement.pdf;

/** A rendered PDF and the name it is downloaded under ({@code KP_K1_2026_0001.pdf}); never stored. */
public record PdfFile(String fileName, byte[] content) {
}
