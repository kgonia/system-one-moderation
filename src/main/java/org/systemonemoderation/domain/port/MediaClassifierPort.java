package org.systemonemoderation.domain.port;

import org.systemonemoderation.domain.model.EvaluationResult.MediaEvaluation;
import org.systemonemoderation.domain.model.IncomingMessage.MediaAttachment;

import java.util.List;

// C-004: Optional image attachment moderation port (OpenAI omni-moderation-latest).
public interface MediaClassifierPort {
    boolean isEnabled();
    MediaEvaluation classify(List<MediaAttachment> attachments);
}
