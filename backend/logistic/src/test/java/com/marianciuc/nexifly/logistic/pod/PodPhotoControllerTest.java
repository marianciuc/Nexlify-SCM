package com.marianciuc.nexifly.logistic.pod;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.autoconfigure.NexlifyJwtAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifySecurityAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyWebAutoConfiguration;
import com.marianciuc.nexifly.commons.error.ForbiddenException;
import com.marianciuc.nexifly.commons.test.TestJwtDecoderAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.logistic.carrier.CarrierScopeResolver;
import com.marianciuc.nexifly.logistic.carrier.DriverAccounts;
import com.marianciuc.nexifly.logistic.carrier.LogisticEntitlements;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Web slice of the PoD photo API: multipart upload (DRIVER only), private download headers, 403 problem code. */
@WebMvcTest(controllers = PodPhotoController.class)
@EnableConfigurationProperties(LogisticsProperties.class)
@Import({SecurityConfig.class, CarrierScopeResolver.class, PodPhotoConfig.class, com.marianciuc.nexifly.logistic.common.Json.class})
@ImportAutoConfiguration({TestJwtDecoderAutoConfiguration.class, NexlifyJwtAutoConfiguration.class,
        NexlifySecurityAutoConfiguration.class, NexlifyWebAutoConfiguration.class})
class PodPhotoControllerTest {

    private static final UUID STOP = UUID.fromString("5a1b2c3d-0000-4000-8000-000000000001");
    private static final UUID PHOTO = UUID.fromString("5a1b2c3d-0000-4000-8000-0000000000aa");

    @Autowired
    MockMvc mvc;
    @MockitoBean
    LogisticEntitlements entitlements;
    @MockitoBean
    DriverAccounts driverAccounts;
    @MockitoBean
    PodPhotoService photos;

    private static <B extends org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder<B>> B as(
            B req, String role) {
        return req.header("Authorization", TestJwts.bearer("11111111-1111-1111-1111-111111111111",
                "00000000-0000-0000-0000-000000000001", role, "CARRY"));
    }

    @Test
    void driverUploadsMultipart() throws Exception {
        when(photos.upload(any(), eq(STOP), anyList(), any())).thenReturn(List.of(new PodPhotoService.PodPhoto(PHOTO.toString(),
                STOP.toString(), 1, "image/jpeg", 10, "ab", "2026-11-27T10:00:00Z", "/api/v1/logistics/pod/photos/" + PHOTO)));
        MockMultipartFile file = new MockMultipartFile("file", "a.jpg", "image/jpeg", ImageSignatureTest.JPEG);

        mvc.perform(as(multipart("/api/v1/logistics/driver/stops/{id}/pod/photos", STOP).file(file), "DRIVER"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$[0].id").value(PHOTO.toString()))
                .andExpect(jsonPath("$[0].contentType").value("image/jpeg"))
                .andExpect(jsonPath("$[0].url").value("/api/v1/logistics/pod/photos/" + PHOTO));
        mvc.perform(as(multipart("/api/v1/logistics/driver/stops/{id}/pod/photos", STOP).file(file), "PURCHASER"))
                .andExpect(status().isForbidden());
    }

    @Test
    void downloadIsPrivateAndTyped() throws Exception {
        PodPhotoStore.PhotoMeta meta = new PodPhotoStore.PhotoMeta(PHOTO, STOP, 2, "image/png",
                ImageSignatureTest.PNG.length, "abc", Instant.parse("2026-11-27T10:00:00Z"));
        when(photos.download(PHOTO)).thenReturn(new PodPhotoStore.Photo(meta, ImageSignatureTest.PNG));

        mvc.perform(as(get("/api/v1/logistics/pod/photos/{id}", PHOTO), "PURCHASER"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/png"))
                .andExpect(header().string("Content-Length", String.valueOf(ImageSignatureTest.PNG.length)))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("private")))
                .andExpect(content().bytes(ImageSignatureTest.PNG));
    }

    @Test
    void foreignCompanyGets403WithCode() throws Exception {
        when(photos.ofStop(STOP)).thenThrow(new ForbiddenException("POD_ACCESS_DENIED", "no"));

        mvc.perform(as(get("/api/v1/logistics/stops/{id}/pod/photos", STOP), "PURCHASER"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("POD_ACCESS_DENIED"));
        mvc.perform(get("/api/v1/logistics/stops/{id}/pod/photos", STOP)).andExpect(status().isUnauthorized());
    }

    @Test
    void uploadAboveTheServletLimitIs413() throws Exception {
        new PodPhotoConfig.UploadLimitAdvice();
        org.assertj.core.api.Assertions.assertThat(new PodPhotoConfig.UploadLimitAdvice()
                        .tooLarge(new org.springframework.web.multipart.MaxUploadSizeExceededException(10))
                        .getStatusCode().value()).isEqualTo(413);
    }
}
