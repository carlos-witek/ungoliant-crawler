package org.carlos.ungoliant.hunter;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Two modes in one jar:
 *
 * <ul>
 * <li>{@code java -jar ungoliant-hunter.jar} runs the crawling service, which
 * listens on the page-links queue;
 * <li>{@code java -jar ungoliant-hunter.jar seed <url-file>} posts the file's
 * URLs to that queue and exits.
 * </ul>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class HunterApplication {

    public static final String SEED_PROFILE = "seed";

    public static void main(final String[] args) {
        final SpringApplication app = new SpringApplication(HunterApplication.class);
        if (args.length > 0 && args[0].equals(SEED_PROFILE)) {
            app.setAdditionalProfiles(SEED_PROFILE);
            System.exit(SpringApplication.exit(app.run(args)));
        }
        app.run(args);
    }
}
