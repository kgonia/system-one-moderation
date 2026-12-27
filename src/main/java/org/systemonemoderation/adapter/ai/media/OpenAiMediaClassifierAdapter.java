package org.systemonemoderation.adapter.ai.media;

import io.quarkus.rest.client.reactive.QuarkusRestClientBuilder;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.systemonemoderation.adapter.ai.media.OpenAiModerationApiClient.ImageInput;
import org.systemonemoderation.adapter.ai.media.OpenAiModerationApiClient.ModerationItem;
import org.systemonemoderation.adapter.ai.media.OpenAiModerationApiClient.ModerationRequest;
import org.systemonemoderation.adapter.ai.media.OpenAiModerationApiClient.ModerationResponse;
import org.systemonemoderation.application.InstanceConfig;
import org.systemonemoderation.domain.model.EvaluationResult.MediaEvaluation;
import org.systemonemoderation.domain.model.IncomingMessage.MediaAttachment;
import org.systemonemoderation.domain.port.MediaClassifierPort;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

// ADR-002 / C-004: Optional OpenAI omni-moderation-latest adapter for image and GIF preview frames.
@ApplicationScoped
public class OpenAiMediaClassifierAdapter implements MediaClassifierPort {

    private final InstanceConfig config;
    private volatile OpenAiModerationApiClient client;

    @Inject
    public OpenAiMediaClassifierAdapter(InstanceConfig config) {
        this.config = config;
    }

    // UC-003 BR-003: Activated exclusively when OPENAI_API_KEY is supplied.
    @Override
    public boolean isEnabled() {
        return config.mediaClassifier().apiKey().map(k -> !k.isBlank()).orElse(false);
    }

    // UC-002 BR-008: Classify image attachments and GIF preview frames via omni-moderation-latest.
    @Override
    public MediaEvaluation classify(List<MediaAttachment> attachments) {
        if (!isEnabled() || attachments == null || attachments.isEmpty()) {
            return null;
        }
        String apiKey = config.mediaClassifier().apiKey().orElse("");
        List<ImageInput> inputs = attachments.stream()
                .map(att -> ImageInput.ofUrl(att.url()))
                .toList();

        ModerationRequest request = new ModerationRequest(config.mediaClassifier().model(), inputs);
        ModerationResponse response = getOrCreateClient().moderate("Bearer " + apiKey, request);

        String topCategory = "none";
        double topScore = 0.0;
        if (response != null && response.results() != null) {
            for (ModerationItem item : response.results()) {
                if (item.categoryScores() == null) {
                    continue;
                }
                for (Map.Entry<String, Double> entry : item.categoryScores().entrySet()) {
                    if (entry.getValue() != null && entry.getValue() > topScore) {
                        topScore = entry.getValue();
                        topCategory = entry.getKey();
                    }
                }
            }
        }
        return new MediaEvaluation(topCategory, BigDecimal.valueOf(topScore));
    }

    private OpenAiModerationApiClient getOrCreateClient() {
        if (client == null) {
            synchronized (this) {
                if (client == null) {
                    client = QuarkusRestClientBuilder.newBuilder()
                            .baseUri(URI.create(config.mediaClassifier().baseUrl().trim()))
                            .connectTimeout(config.mediaClassifier().connectTimeoutMs(), TimeUnit.MILLISECONDS)
                            .readTimeout(config.mediaClassifier().readTimeoutMs(), TimeUnit.MILLISECONDS)
                            .build(OpenAiModerationApiClient.class);
                }
            }
        }
        return client;
    }
}
