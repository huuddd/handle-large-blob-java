package com.blobservice.controller;

import com.blobservice.event.MinioEvent;
import com.blobservice.event.MinioEventHandler;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * Webhook Controller for MinIO Events
 * 
 * MinIO can be configured to send webhook notifications when objects are created/deleted.
 * This allows the server to update file status without polling.
 * 
 * Configure MinIO webhook:
 * mc admin config set myminio notify_webhook:1 endpoint="http://app:8081/api/v1/webhooks/minio"
 * mc event add myminio/uploads arn:minio:sqs::1:webhook --event put,delete
 */
@RestController
@RequestMapping("/api/v1/webhooks")
@RequiredArgsConstructor
@Slf4j
public class WebhookController {

    private final MinioEventHandler minioEventHandler;

    @PostMapping("/minio")
    public ResponseEntity<Void> handleMinioWebhook(@RequestBody MinioEvent event) {
        log.debug("Received MinIO webhook: {}", event.getEventName());

        try {
            if (event.getRecords() != null && !event.getRecords().isEmpty()) {
                String eventName = event.getRecords().get(0).getEventName();
                
                if (eventName.startsWith("s3:ObjectCreated")) {
                    minioEventHandler.handleObjectCreated(event);
                } else if (eventName.startsWith("s3:ObjectRemoved")) {
                    minioEventHandler.handleObjectRemoved(event);
                }
            }
            
            return ResponseEntity.ok().build();
            
        } catch (Exception e) {
            log.error("Error processing MinIO webhook", e);
            return ResponseEntity.internalServerError().build();
        }
    }
}
