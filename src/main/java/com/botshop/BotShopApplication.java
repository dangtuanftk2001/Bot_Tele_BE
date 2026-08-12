package com.botshop;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

@SpringBootApplication
@EnableAsync
public class BotShopApplication {

    public static void main(String[] args) {
        SpringApplication.run(BotShopApplication.class, args);
    }
}
