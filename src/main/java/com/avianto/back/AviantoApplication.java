package com.avianto.back;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class AviantoApplication {
  public static void main(String[] args) { SpringApplication.run(AviantoApplication.class, args); }
}
