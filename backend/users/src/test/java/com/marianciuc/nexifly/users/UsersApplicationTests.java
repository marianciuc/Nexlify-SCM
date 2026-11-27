package com.marianciuc.nexifly.users;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("local")
@Import({TestContainers.class, TestRegistry.class})
@Tag("integration")
class UsersApplicationTests {

    @Test
    void contextLoads() {
    }
}
