package org.carlos.ungoliant.sentinel;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/** Checks the wiring; queue listeners are off so no LocalStack is needed. */
@SpringBootTest(properties = "listeners.enabled=false")
class SentinelApplicationTests {

    @Test
    void contextLoads() {}
}
