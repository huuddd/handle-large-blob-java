package com.blobservice.event;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.List;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class MinioEvent {

    @JsonProperty("EventName")
    private String eventName;

    @JsonProperty("Key")
    private String key;

    @JsonProperty("Records")
    private List<Record> records;

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Record {
        
        @JsonProperty("eventVersion")
        private String eventVersion;

        @JsonProperty("eventSource")
        private String eventSource;

        @JsonProperty("awsRegion")
        private String awsRegion;

        @JsonProperty("eventTime")
        private String eventTime;

        @JsonProperty("eventName")
        private String eventName;

        @JsonProperty("s3")
        private S3 s3;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class S3 {
        
        @JsonProperty("bucket")
        private Bucket bucket;

        @JsonProperty("object")
        private S3Object object;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Bucket {
        
        @JsonProperty("name")
        private String name;

        @JsonProperty("arn")
        private String arn;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class S3Object {
        
        @JsonProperty("key")
        private String key;

        @JsonProperty("size")
        private Long size;

        @JsonProperty("eTag")
        private String eTag;

        @JsonProperty("contentType")
        private String contentType;
    }
}
