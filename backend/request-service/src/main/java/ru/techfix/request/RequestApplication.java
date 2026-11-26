package ru.techfix.request;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@org.springframework.scheduling.annotation.EnableScheduling
@org.springframework.context.annotation.Import(ru.techfix.security.AccessControl.class)
public class RequestApplication {
    public static void main(String[] args) { SpringApplication.run(RequestApplication.class, args); }
}
