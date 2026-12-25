package com.tomato.auth;

import com.tomato.security.Role;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Creates the admin account from the environment; admins cannot self register. */
@Component
public class AdminBootstrap implements ApplicationRunner {

    private final AuthService auth;
    private final UserRepository users;
    private final String email;
    private final String password;

    public AdminBootstrap(AuthService auth, UserRepository users,
                          @Value("${tomato.admin.email}") String email,
                          @Value("${tomato.admin.password}") String password) {
        this.auth = auth;
        this.users = users;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!email.isBlank() && !password.isBlank() && users.findByEmail(email.toLowerCase()).isEmpty()) {
            auth.register(Role.ADMIN, "Admin", email, password, null, 0);
        }
    }
}
