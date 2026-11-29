package org.carlos.ungoliant.hunter.config;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.carlos.ungoliant.hunter.HunterApplication;
import org.carlos.ungoliant.hunter.services.seed.SeedCommand;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Beans for the one-off {@code seed} command; the crawling service beans are
 * not created in this mode.
 */
@Configuration(proxyBeanMethods = false)
@Profile(HunterApplication.SEED_PROFILE)
class SeedConfig {

    @Bean
    SeedRun seedRun(final SeedCommand command) {
        return new SeedRun(command);
    }

    /**
     * Runs the command once the context is up and remembers its exit code for
     * {@link HunterApplication}.
     */
    @RequiredArgsConstructor(access = AccessLevel.PACKAGE)
    static final class SeedRun implements ApplicationRunner, ExitCodeGenerator {

        private final SeedCommand command;
        private int exitCode;

        @Override
        public void run(final ApplicationArguments args) {
            exitCode = command.run(args.getNonOptionArgs());
        }

        @Override
        public int getExitCode() {
            return exitCode;
        }
    }
}
