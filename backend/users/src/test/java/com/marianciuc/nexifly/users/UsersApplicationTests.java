package com.marianciuc.nexifly.users;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("local")
@Import(TestContainers.class)
class UsersApplicationTests {

    @Test
    void contextLoads() {
    }
}
