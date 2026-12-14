package com.marianciuc.nexifly.logistic.courier.inpost;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.marianciuc.nexifly.logistic.courier.CarrierException;
import com.marianciuc.nexifly.logistic.courier.CarrierException.Kind;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.Address;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.LabelFormat;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.ParcelRequest;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.ProviderParcel;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.Receiver;
import com.marianciuc.nexifly.logistic.courier.CarrierPort.ServiceType;
import com.marianciuc.nexifly.logistic.courier.CourierProperties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** WS-7 contract of the ShipX adapter against WireMock: create, asynchronous tracking number, label, empty body, timeout. */
class InPostShipXCarrierTest {

    private static final String ORG = "4242";
    private static WireMockServer wm;
    private InPostShipXCarrier carrier;

    @BeforeAll
    static void start() {
        wm = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wm.start();
    }

    @AfterAll
    static void stop() {
        wm.stop();
    }

    @BeforeEach
    void setUp() {
        wm.resetAll();
        carrier = new InPostShipXCarrier(new CourierProperties.InPost(wm.baseUrl() + "/", "secret-token", ORG,
                Duration.ofSeconds(2), Duration.ofMillis(800)));
    }

    private static final Receiver RECEIVER = new Receiver("Sklep Sp. z o.o.", "Jan", "Kowalski", "jan@example.pl", "600100200");

    private static ParcelRequest locker() {
        return new ParcelRequest(ServiceType.LOCKER, "B", 1500, RECEIVER, "KRA010", null, "ZS/1", "kruche");
    }

    private static ParcelRequest courier() {
        return new ParcelRequest(ServiceType.COURIER, "C", 12500, RECEIVER, null,
                new Address("Cybernetyki", "10", "Warszawa", "02-677"), null, null);
    }

    @Test
    void createsLockerShipmentAsynchronouslyWithoutTrackingNumber() {
        wm.stubFor(post(urlEqualTo("/v1/organizations/" + ORG + "/shipments")).willReturn(aResponse().withStatus(201)
                .withHeader("Content-Type", "application/json").withBody("{\"id\":987654,\"status\":\"created\",\"tracking_number\":null}")));

        ProviderParcel p = carrier.createShipment(locker());

        assertThat(p.providerId()).isEqualTo("987654");
        assertThat(p.rawStatus()).isEqualTo("created");
        assertThat(p.trackingNumber()).isNull();
        wm.verify(postRequestedFor(urlEqualTo("/v1/organizations/" + ORG + "/shipments"))
                .withHeader("Authorization", equalTo("Bearer secret-token"))
                .withRequestBody(equalToJson("""
                        {"service":"inpost_locker_standard",
                         "receiver":{"company_name":"Sklep Sp. z o.o.","first_name":"Jan","last_name":"Kowalski",
                                     "email":"jan@example.pl","phone":"600100200"},
                         "parcels":{"template":"medium"},
                         "custom_attributes":{"target_point":"KRA010","sending_method":"dispatch_order"},
                         "reference":"ZS/1","comments":"kruche"}""")));
    }

    @Test
    void createsCourierShipmentWithAddressAndDimensions() {
        wm.stubFor(post(urlEqualTo("/v1/organizations/" + ORG + "/shipments")).willReturn(aResponse().withStatus(200)
                .withBody("{\"id\":\"55\",\"status\":\"created\",\"tracking_number\":\"\"}")));

        ProviderParcel p = carrier.createShipment(courier());

        assertThat(p.providerId()).isEqualTo("55");
        assertThat(p.trackingNumber()).isNull();
        wm.verify(postRequestedFor(urlEqualTo("/v1/organizations/" + ORG + "/shipments")).withRequestBody(equalToJson("""
                {"service":"inpost_courier_standard",
                 "receiver":{"company_name":"Sklep Sp. z o.o.","first_name":"Jan","last_name":"Kowalski","email":"jan@example.pl",
                             "phone":"600100200","address":{"street":"Cybernetyki","building_number":"10","city":"Warszawa",
                             "post_code":"02-677","country_code":"PL"}},
                 "parcels":[{"dimensions":{"length":"640","width":"380","height":"410","unit":"mm"},
                             "weight":{"amount":"12.5","unit":"kg"},"is_non_standard":false}]}""")));
    }

    @Test
    void templatesOfTheThreeSizes() {
        assertThat(InPostShipXCarrier.template("A")).isEqualTo("small");
        assertThat(InPostShipXCarrier.template("B")).isEqualTo("medium");
        assertThat(InPostShipXCarrier.template("C")).isEqualTo("large");
        assertThatThrownBy(() -> InPostShipXCarrier.template("D")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void trackingNumberArrivesWithALaterPoll() {
        wm.stubFor(get(urlEqualTo("/v1/shipments/987654")).inScenario("async").whenScenarioStateIs("Started")
                .willReturn(aResponse().withBody("{\"id\":987654,\"status\":\"offer_selected\",\"tracking_number\":null}"))
                .willSetStateTo("confirmed"));
        wm.stubFor(get(urlEqualTo("/v1/shipments/987654")).inScenario("async").whenScenarioStateIs("confirmed")
                .willReturn(aResponse().withBody("{\"id\":987654,\"status\":\"confirmed\",\"tracking_number\":\"620000000000000000000001\"}")));

        ProviderParcel first = carrier.getStatus("987654");
        ProviderParcel second = carrier.getStatus("987654");

        assertThat(first.rawStatus()).isEqualTo("offer_selected");
        assertThat(first.trackingNumber()).isNull();
        assertThat(second.rawStatus()).isEqualTo("confirmed");
        assertThat(second.trackingNumber()).isEqualTo("620000000000000000000001");
    }

    @Test
    void fetchesPdfLabel() {
        byte[] pdf = "%PDF-1.4 fake".getBytes();
        wm.stubFor(get(urlPathEqualTo("/v1/shipments/987654/label")).withQueryParam("format", equalTo("pdf"))
                .willReturn(aResponse().withHeader("Content-Type", "application/pdf").withBody(pdf)));

        assertThat(carrier.getLabel("987654", LabelFormat.PDF)).isEqualTo(pdf);
        wm.verify(getRequestedFor(urlPathEqualTo("/v1/shipments/987654/label")).withHeader("Authorization", equalTo("Bearer secret-token")));
    }

    @Test
    void labelOfAnUnconfirmedShipmentIsNotReady() {
        wm.stubFor(get(urlPathEqualTo("/v1/shipments/1/label")).willReturn(aResponse().withStatus(422)
                .withBody("{\"error\":\"invalid_action\"}")));

        assertThatThrownBy(() -> carrier.getLabel("1", LabelFormat.ZPL)).isInstanceOfSatisfying(CarrierException.class,
                e -> assertThat(e.kind()).isEqualTo(Kind.NOT_READY));
    }

    @Test
    void emptyBodyOnCreateIsAnErrorAndIsNotRepeated() {
        wm.stubFor(post(urlEqualTo("/v1/organizations/" + ORG + "/shipments")).willReturn(aResponse().withStatus(200)));

        assertThatThrownBy(() -> carrier.createShipment(locker())).isInstanceOfSatisfying(CarrierException.class,
                e -> assertThat(e.kind()).isEqualTo(Kind.EMPTY_RESPONSE));
        wm.verify(1, postRequestedFor(urlEqualTo("/v1/organizations/" + ORG + "/shipments")));
    }

    @Test
    void emptyBodyOnReadIsRepeatedOnceThenAnError() {
        wm.stubFor(get(urlEqualTo("/v1/shipments/9")).willReturn(aResponse().withStatus(200)));

        assertThatThrownBy(() -> carrier.getStatus("9")).isInstanceOfSatisfying(CarrierException.class,
                e -> assertThat(e.kind()).isEqualTo(Kind.EMPTY_RESPONSE));
        wm.verify(2, getRequestedFor(urlEqualTo("/v1/shipments/9")));
    }

    @Test
    void emptyBodyThenAnswerSucceedsOnTheRepeat() {
        wm.stubFor(get(urlEqualTo("/v1/shipments/9")).inScenario("flaky").whenScenarioStateIs("Started")
                .willReturn(aResponse().withStatus(200)).willSetStateTo("ok"));
        wm.stubFor(get(urlEqualTo("/v1/shipments/9")).inScenario("flaky").whenScenarioStateIs("ok")
                .willReturn(aResponse().withBody("{\"id\":9,\"status\":\"confirmed\",\"tracking_number\":\"T9\"}")));

        assertThat(carrier.getStatus("9").trackingNumber()).isEqualTo("T9");
    }

    @Test
    void slowAnswerIsATimeout() {
        wm.stubFor(get(urlEqualTo("/v1/shipments/7")).willReturn(aResponse().withFixedDelay(2000)
                .withBody("{\"id\":7,\"status\":\"created\"}")));

        assertThatThrownBy(() -> carrier.getStatus("7")).isInstanceOfSatisfying(CarrierException.class,
                e -> assertThat(e.kind()).isEqualTo(Kind.TIMEOUT));
    }

    @Test
    void errorsAreMappedByStatusAndNeverEchoTheToken() {
        wm.stubFor(post(urlEqualTo("/v1/organizations/" + ORG + "/shipments")).willReturn(aResponse().withStatus(400)
                .withBody("{\"message\":\"Validation failed\",\"details\":{\"target_point\":[\"does_not_exist\"]}}")));
        wm.stubFor(get(urlEqualTo("/v1/shipments/1")).willReturn(aResponse().withStatus(403)));
        wm.stubFor(get(urlEqualTo("/v1/shipments/2")).willReturn(aResponse().withStatus(503)));
        wm.stubFor(get(urlEqualTo("/v1/shipments/3")).willReturn(aResponse().withStatus(200).withBody("[1,2]")));
        wm.stubFor(get(urlEqualTo("/v1/shipments/4")).willReturn(aResponse().withStatus(200).withBody("not json")));
        wm.stubFor(get(urlEqualTo("/v1/shipments/5")).willReturn(aResponse().withStatus(200).withBody("{\"status\":\"created\"}")));

        assertThatThrownBy(() -> carrier.createShipment(locker())).isInstanceOfSatisfying(CarrierException.class, e -> {
            assertThat(e.kind()).isEqualTo(Kind.REJECTED);
            assertThat(e.getMessage()).contains("target_point").doesNotContain("secret-token");
        });
        assertThatThrownBy(() -> carrier.getStatus("1")).isInstanceOfSatisfying(CarrierException.class, e -> {
            assertThat(e.kind()).isEqualTo(Kind.UNAVAILABLE);
            assertThat(e.getMessage()).doesNotContain("secret-token");
        });
        assertThatThrownBy(() -> carrier.getStatus("2")).isInstanceOfSatisfying(CarrierException.class,
                e -> assertThat(e.kind()).isEqualTo(Kind.UNAVAILABLE));
        assertThatThrownBy(() -> carrier.getStatus("3")).isInstanceOfSatisfying(CarrierException.class,
                e -> assertThat(e.kind()).isEqualTo(Kind.EMPTY_RESPONSE));
        assertThatThrownBy(() -> carrier.getStatus("4")).isInstanceOfSatisfying(CarrierException.class,
                e -> assertThat(e.kind()).isEqualTo(Kind.UNAVAILABLE));
        assertThatThrownBy(() -> carrier.getStatus("5")).isInstanceOfSatisfying(CarrierException.class,
                e -> assertThat(e.kind()).isEqualTo(Kind.EMPTY_RESPONSE));
    }

    @Test
    void cancelAcceptsNoContentAndSurfacesInvalidAction() {
        wm.stubFor(delete(urlEqualTo("/v1/shipments/10")).willReturn(aResponse().withStatus(204)));
        wm.stubFor(delete(urlEqualTo("/v1/shipments/11")).willReturn(aResponse().withStatus(422).withBody("{\"error\":\"invalid_action\"}")));

        carrier.cancel("10");
        assertThatThrownBy(() -> carrier.cancel("11")).isInstanceOfSatisfying(CarrierException.class,
                e -> assertThat(e.kind()).isEqualTo(Kind.REJECTED));
    }

    @Test
    void providerIdsAreValidatedBeforeTheyReachAUrl() {
        assertThatThrownBy(() -> carrier.getStatus("../organizations")).isInstanceOf(CarrierException.class);
        assertThatThrownBy(() -> carrier.cancel(null)).isInstanceOf(CarrierException.class);
    }

    @Test
    void connectionRefusedIsUnavailableAndOrganizationMustBeNumeric() {
        InPostShipXCarrier dead = new InPostShipXCarrier(new CourierProperties.InPost("http://127.0.0.1:1", "t", ORG,
                Duration.ofMillis(300), Duration.ofMillis(300)));
        assertThatThrownBy(() -> dead.getStatus("1")).isInstanceOfSatisfying(CarrierException.class,
                e -> assertThat(e.kind()).isEqualTo(Kind.UNAVAILABLE));
        assertThatThrownBy(() -> new InPostShipXCarrier(new CourierProperties.InPost("http://x", "t", "12/../3",
                Duration.ofSeconds(1), Duration.ofSeconds(1)))).isInstanceOf(IllegalArgumentException.class);
        assertThat(new CourierProperties.InPost("http://x", "tok", "1", null, null).toString()).doesNotContain("tok");
        assertThat(new CourierProperties.InPost("http://x", " ", "1", null, null).configured()).isFalse();
        assertThat(carrier.code()).isEqualTo("INPOST");
    }
}
