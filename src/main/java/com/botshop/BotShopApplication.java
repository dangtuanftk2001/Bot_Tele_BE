package com.botshop;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import org.springframework.scheduling.annotation.EnableAsync;

@SpringBootApplication
@EnableAsync
public class BotShopApplication {

    public static void main(String[] args) {
        SpringApplication.run(BotShopApplication.class, args);
    }

    @Bean
    public org.springframework.boot.CommandLineRunner initData(
            com.botshop.user.UserRepository userRepository,
            org.springframework.security.crypto.password.PasswordEncoder passwordEncoder) {
        return args -> {
            if (!userRepository.existsByUsername("admin")) {
                com.botshop.user.User admin = com.botshop.user.User.builder()
                        .username("admin")
                        .password(passwordEncoder.encode("admin123"))
                        .fullName("Super Admin")
                        .email("admin@botshop.local")
                        .role(com.botshop.user.Role.ADMIN)
                        .isActive(true)
                        .build();
                userRepository.save(admin);
                System.out.println("========== DEFAULT ADMIN CREATED ==========");
                System.out.println("Username: admin");
                System.out.println("Password: admin123");
                System.out.println("===========================================");
            }
        };
    }
}
