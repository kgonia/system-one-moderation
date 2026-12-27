package org.systemonemoderation.adapter.ai.media;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import java.util.List;
import java.util.Map;

@Path("/v1/moderations")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public interface OpenAiModerationApiClient {

    @POST
    ModerationResponse moderate(
            @HeaderParam("Authorization") String authorization,
            ModerationRequest request
    );

    record ModerationRequest(
            String model,
            List<ImageInput> input
    ) {
    }

    record ImageInput(
            String type,
            @JsonProperty("image_url") ImageUrl imageUrl
    ) {
        public static ImageInput ofUrl(String url) {
            return new ImageInput("image_url", new ImageUrl(url));
        }
    }

    record ImageUrl(String url) {
    }

    record ModerationResponse(
            List<ModerationItem> results
    ) {
    }

    record ModerationItem(
            boolean flagged,
            @JsonProperty("category_scores") Map<String, Double> categoryScores
    ) {
    }
}
