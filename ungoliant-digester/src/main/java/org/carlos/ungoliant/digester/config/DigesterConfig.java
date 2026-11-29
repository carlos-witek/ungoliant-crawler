package org.carlos.ungoliant.digester.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class DigesterConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

}
