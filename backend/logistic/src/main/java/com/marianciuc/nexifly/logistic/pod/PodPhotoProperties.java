package com.marianciuc.nexifly.logistic.pod;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code logistics.pod.*}: PoD photo limits (vault 10 §5 "фото ≤ 2 МБ", A05) and retention (A04, 90 days).
 *
 * @param maxFileBytes      largest accepted photo (bytes)
 * @param maxPhotosPerStop  photos per delivery stop
 * @param allowedTypes      accepted content types, checked against the file signature (magic bytes)
 * @param retention         photos older than this are deleted by the daily job
 */
@ConfigurationProperties("logistics.pod")
public record PodPhotoProperties(Long maxFileBytes, Integer maxPhotosPerStop, List<String> allowedTypes,
                                 Duration retention) {

    public PodPhotoProperties {
        maxFileBytes = maxFileBytes == null || maxFileBytes <= 0 ? 2L * 1024 * 1024 : maxFileBytes;
        maxPhotosPerStop = maxPhotosPerStop == null || maxPhotosPerStop <= 0 ? 6 : maxPhotosPerStop;
        allowedTypes = allowedTypes == null || allowedTypes.isEmpty()
                ? List.of(ImageSignature.JPEG, ImageSignature.PNG, ImageSignature.WEBP) : List.copyOf(allowedTypes);
        retention = retention == null ? Duration.ofDays(90) : retention;
    }
}
