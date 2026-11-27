package com.marianciuc.nexifly.logistic.pod;

import java.util.List;

import com.marianciuc.nexifly.commons.web.ProblemDetails;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/** PoD photo settings and the 413 of a multipart body above the servlet limit ({@code spring.servlet.multipart}). */
@Configuration
@EnableConfigurationProperties(PodPhotoProperties.class)
public class PodPhotoConfig {

    @RestControllerAdvice
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public static class UploadLimitAdvice {

        @ExceptionHandler(MaxUploadSizeExceededException.class)
        public ResponseEntity<ProblemDetail> tooLarge(MaxUploadSizeExceededException ex) {
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(ProblemDetails.of(
                    HttpStatus.CONTENT_TOO_LARGE, "POD_PHOTO_TOO_LARGE", "Upload exceeds the request size limit",
                    List.of()));
        }
    }
}
