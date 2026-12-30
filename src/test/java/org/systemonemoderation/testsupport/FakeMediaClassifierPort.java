package org.systemonemoderation.testsupport;

import io.quarkus.test.Mock;
import jakarta.enterprise.context.ApplicationScoped;
import org.systemonemoderation.domain.model.EvaluationResult.MediaEvaluation;
import org.systemonemoderation.domain.model.IncomingMessage.MediaAttachment;
import org.systemonemoderation.domain.port.MediaClassifierPort;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * Reusable in-process fake for MediaClassifierPort (OpenAI omni-moderation-latest).
 */
@Mock
@ApplicationScoped
public class FakeMediaClassifierPort implements MediaClassifierPort {

    private final List<List<MediaAttachment>> calls = new CopyOnWriteArrayList<>();
    private volatile boolean enabled = false;
    private volatile Supplier<MediaEvaluation> behavior =
            () -> new MediaEvaluation("none", new BigDecimal("0.0200"));

    public void reset() {
        calls.clear();
        enabled = false;
        behavior = () -> new MediaEvaluation("none", new BigDecimal("0.0200"));
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public void willReturn(MediaEvaluation evaluation) {
        this.behavior = () -> evaluation;
    }

    public void willFailWith(RuntimeException exception) {
        this.behavior = () -> {
            throw exception;
        };
    }

    public List<List<MediaAttachment>> calls() {
        return List.copyOf(calls);
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public MediaEvaluation classify(List<MediaAttachment> attachments) {
        if (!enabled) {
            return null;
        }
        calls.add(List.copyOf(attachments));
        return behavior.get();
    }
}
