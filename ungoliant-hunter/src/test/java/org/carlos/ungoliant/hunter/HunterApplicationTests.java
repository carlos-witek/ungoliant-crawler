package org.carlos.ungoliant.hunter;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import java.util.function.Consumer;
import org.carlos.ungoliant.hunter.support.StubSqsConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import software.amazon.awssdk.services.sqs.SqsClient;

/** Checks the wiring of the crawling service, against a stand-in for SQS. */
@SpringBootTest
@Import(StubSqsConfig.class)
class HunterApplicationTests {

    @Autowired
    SqsClient sqs;

    @Test
    @SuppressWarnings("unchecked")
    void pollsForLinksOnceStarted() {
        verify(sqs, timeout(5_000).atLeastOnce()).receiveMessage(any(Consumer.class));
    }
}
