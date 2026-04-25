package com.blobservice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class LargeBlobServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(LargeBlobServiceApplication.class, args);
    }
}
