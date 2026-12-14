package com.imagehub.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling // runs OutboxRelay
public class ImageHubApiApplication {

	public static void main(String[] args) {
		SpringApplication.run(ImageHubApiApplication.class, args);
	}

}
