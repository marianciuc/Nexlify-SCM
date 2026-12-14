package com.marianciuc.nexifly.logistic.pod;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.logistic.carrier.CarrierScopeResolver;
import com.marianciuc.nexifly.logistic.common.Roles;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * PoD photos (SCR-505 upload, order view / dispute evidence download). Upload is multipart (part {@code file},
 * repeatable); the stored type comes from the file signature. Downloads are private ({@code Cache-Control: private},
 * {@code nosniff}).
 */
@RestController
@RequestMapping("/api/v1/logistics")
public class PodPhotoController {

    private final PodPhotoService photos;
    private final CarrierScopeResolver resolver;

    public PodPhotoController(PodPhotoService photos, CarrierScopeResolver resolver) {
        this.photos = photos;
        this.resolver = resolver;
    }

    @PostMapping(path = "/driver/stops/{stopId}/pod/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(Roles.DRIVER)
    public ResponseEntity<List<PodPhotoService.PodPhoto>> upload(@PathVariable UUID stopId,
                                                                 @RequestPart(name = "file", required = false)
                                                                 List<MultipartFile> file) {
        String email = TenantContext.current().map(CurrentUser::email).orElse(null);
        return ResponseEntity.status(HttpStatus.CREATED).body(photos.upload(resolver.forDriver(), stopId, file, email));
    }

    @GetMapping("/stops/{stopId}/pod/photos")
    @PreAuthorize("isAuthenticated()")
    public List<PodPhotoService.PodPhoto> ofStop(@PathVariable UUID stopId) {
        return photos.ofStop(stopId);
    }

    @GetMapping("/orders/{orderId}/pod/photos")
    @PreAuthorize("isAuthenticated()")
    public List<PodPhotoService.StopPhotos> ofOrder(@PathVariable UUID orderId) {
        return photos.ofOrder(orderId);
    }

    @GetMapping("/pod/photos/{photoId}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<byte[]> download(@PathVariable UUID photoId) {
        PodPhotoStore.Photo photo = photos.download(photoId);
        String ext = switch (photo.meta().contentType()) {
            case ImageSignature.PNG -> "png";
            case ImageSignature.WEBP -> "webp";
            default -> "jpg";
        };
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(photo.meta().contentType()))
                .contentLength(photo.content().length)
                .cacheControl(CacheControl.noCache().cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename("pod-" + photo.meta().seq() + "-" + photoId + "." + ext).build().toString())
                .eTag("\"" + photo.meta().sha256() + "\"")
                .body(photo.content());
    }
}
