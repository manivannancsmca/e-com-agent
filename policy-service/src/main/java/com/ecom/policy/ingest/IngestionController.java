package com.ecom.policy.ingest;

import java.io.IOException;
import java.net.URI;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.ecom.common.security.CurrentUser;
import com.ecom.policy.ingest.IngestionDtos.IngestMetadata;
import com.ecom.policy.ingest.IngestionDtos.IngestResponse;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/policies")
public class IngestionController {

    private final IngestionService ingestionService;

    public IngestionController(IngestionService ingestionService) {
        this.ingestionService = ingestionService;
    }

    /**
     * Multipart upload with two parts: {@code file} (the PDF or Markdown document) and {@code metadata}
     * (JSON, content type application/json). Example with curl:
     * <pre>
     * curl -H "Authorization: Bearer $TOKEN" \
     *   -F "file=@electronics-returns.md" \
     *   -F 'metadata={"documentKey":"electronics-returns","title":"Electronics Returns","category":"electronics",
     *                 "type":"returns","version":"1.0","status":"ACTIVE"};type=application/json' \
     *   http://localhost:8080/api/v1/policies/ingest
     * </pre>
     */
    @Operation(summary = "Upload a policy document (PDF or Markdown) as a new version")
    @PostMapping(path = "/ingest", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<IngestResponse> ingest(@RequestPart("file") MultipartFile file,
            @Valid @RequestPart("metadata") IngestMetadata metadata, @AuthenticationPrincipal Jwt jwt)
            throws IOException {
        IngestResponse response =
                ingestionService.ingest(file.getBytes(), file.getOriginalFilename(), metadata, CurrentUser.from(jwt));
        if (!response.created()) {
            return ResponseEntity.ok(response); // the same upload was already processed
        }
        return ResponseEntity.created(URI.create("/api/v1/policies/documents/" + response.document().id()))
                .body(response);
    }
}
