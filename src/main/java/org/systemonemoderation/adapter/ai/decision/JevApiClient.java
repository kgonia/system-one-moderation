package org.systemonemoderation.adapter.ai.decision;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import java.util.List;
import java.util.Map;

@Path("/v1/decisions")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public interface JevApiClient {

    @POST
    JevResponse evaluate(
            @HeaderParam("Authorization") String authorization,
            JevRequest request
    );

    record JevRequest(
            String model,
            Map<String, Object> state,
            List<JevQuestion> questions
    ) {
    }

    record JevQuestion(
            String id,
            String type,
            String prompt,
            List<String> choices,
            List<String> levels
    ) {
        public static JevQuestion choice(String id, String prompt, List<String> choices) {
            return new JevQuestion(id, "choice", prompt, choices, null);
        }

        public static JevQuestion score(String id, String prompt, List<String> levels) {
            return new JevQuestion(id, "score", prompt, null, levels);
        }

        public static JevQuestion noul(String id, String prompt) {
            return new JevQuestion(id, "noul", prompt, null, null);
        }
    }

    record JevResponse(
            Map<String, JevAnswer> results
    ) {
    }

    record JevAnswer(
            String value,
            Double probability,
            Double score,
            Double confidence,
            Map<String, Double> probabilities
    ) {
    }
}
