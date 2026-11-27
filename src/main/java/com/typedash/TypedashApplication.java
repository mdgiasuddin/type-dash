package com.typedash;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class TypedashApplication {
    public static void main(String[] args) {
        SpringApplication.run(TypedashApplication.class, args);
    }
}
