package ru.techfix.schedule;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@org.springframework.context.annotation.Import(ru.techfix.security.AccessControl.class)
public class ScheduleApplication {
    public static void main(String[] args) { SpringApplication.run(ScheduleApplication.class, args); }
}
