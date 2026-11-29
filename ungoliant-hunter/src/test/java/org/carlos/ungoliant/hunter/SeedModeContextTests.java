package org.carlos.ungoliant.hunter;

import static org.assertj.core.api.Assertions.assertThat;

import org.carlos.ungoliant.hunter.services.pagelinks.PageLinkHandler;
import org.carlos.ungoliant.hunter.services.pagelinks.PageLinksListener;
import org.carlos.ungoliant.hunter.services.pagelinks.crawl.Crawler;
import org.carlos.ungoliant.hunter.services.seed.SeedCommand;
import org.carlos.ungoliant.hunter.support.StubSqsConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * In seed mode only the seed command is wired: no crawler, no queue listener.
 */
@SpringBootTest(args = "seed")
@ActiveProfiles(HunterApplication.SEED_PROFILE)
@Import(StubSqsConfig.class)
class SeedModeContextTests {

    @Autowired
    ApplicationContext context;

    @Test
    void wiresOnlyTheSeedCommand() {
        assertThat(context.getBeansOfType(SeedCommand.class)).hasSize(1);
        assertThat(context.getBeansOfType(Crawler.class)).isEmpty();
        assertThat(context.getBeansOfType(PageLinkHandler.class)).isEmpty();
        assertThat(context.getBeansOfType(PageLinksListener.class)).isEmpty();
    }
}
