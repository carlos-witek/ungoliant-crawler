package org.carlos.ungoliant.hunter.config;

import java.net.http.HttpClient;
import java.time.Clock;

import org.carlos.ungoliant.hunter.HunterApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * The crawling service. Not created in {@code seed} mode, which only posts URLs
 * and exits.
 */
@Configuration(proxyBeanMethods = false)
@Profile("!" + HunterApplication.SEED_PROFILE)
class HunterConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean(destroyMethod = "close")
    HttpClient httpClient(final HunterProperties props) {
        return HttpClient
            .newBuilder()
            .connectTimeout(props.connectTimeout())
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    }

}
