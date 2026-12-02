package com.arkatasks.login;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Employee start screen after Google sign-in. Registers with Eureka as login-service. */
@SpringBootApplication
public class LoginApplication {
  public static void main(String[] args) {
    SpringApplication.run(LoginApplication.class, args);
  }
}
