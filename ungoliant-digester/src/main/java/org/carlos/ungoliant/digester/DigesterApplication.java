package org.carlos.ungoliant.digester;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class DigesterApplication {

    public static void main(final String[] args) {
        SpringApplication.run(DigesterApplication.class, args);
    }
}
