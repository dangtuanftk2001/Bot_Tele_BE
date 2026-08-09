package com.botshop.config;

import com.botshop.user.Role;
import com.botshop.user.User;
import com.botshop.user.UserRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class DataSeeder implements CommandLineRunner {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public DataSeeder(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public void run(String... args) throws Exception {
        // Kiểm tra xem bảng user đã có tài khoản nào chưa
        if (userRepository.count() == 0) {
            // Tạo tài khoản SUPER_ADMIN đầu tiên
            User admin = User.builder()
                    .username("admin")
                    .password(passwordEncoder.encode("admin"))
                    .fullName("Super Admin")
                    .email("admin@botshop.com")
                    .role(Role.ADMIN)
                    .isActive(true)
                    .build();

            userRepository.save(admin);
            System.out.println("====== ĐÃ TẠO TÀI KHOẢN SUPER ADMIN MẶC ĐỊNH ======");
            System.out.println("Tài khoản: admin");
            System.out.println("Mật khẩu: admin");
            System.out.println("===================================================");
        }
        // Reset thẳng tay pass của tài khoản 'admin' về 'admin' nếu nó chưa đúng
        userRepository.findByUsername("admin").ifPresent(admin -> {
            if (!passwordEncoder.matches("admin", admin.getPassword())) {
                admin.setPassword(passwordEncoder.encode("admin"));
                userRepository.save(admin);
                System.out.println("====== ĐÃ MÃ HÓA LẠI MẬT KHẨU CHO ADMIN TỒN TẠI ======");
            }
        });
    }
}
