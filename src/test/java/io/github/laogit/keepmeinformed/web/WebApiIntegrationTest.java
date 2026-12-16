package io.github.laogit.keepmeinformed.web;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class WebApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void metaDescribesEngineCategoriesAndLimits() throws Exception {
        mockMvc.perform(get("/api/meta"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(jsonPath("$.review.mode").value("auto"))
                .andExpect(jsonPath("$.review.llmConfigured").value(false))
                .andExpect(jsonPath("$.review.effectiveEngine").value("heuristic"))
                .andExpect(jsonPath("$.categories", hasSize(10)))
                .andExpect(jsonPath("$.categories[0].value").value("WORLD"))
                .andExpect(jsonPath("$.categories[0].label").value("World"))
                .andExpect(jsonPath("$.limits.interestsMax").value(20))
                .andExpect(jsonPath("$.limits.interestMaxLength").value(60))
                .andExpect(jsonPath("$.limits.pageSizeMax").value(100))
                .andExpect(jsonPath("$.limits.pageSizeDefault").value(30));
    }

    @Test
    void healthEndpointIsExposedWithoutDetails() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void profileCanBeReadValidatedAndUpdated() throws Exception {
        String originalJson = mockMvc.perform(get("/api/profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.interests", hasSize(2)))
                .andExpect(jsonPath("$.interests[0]").value("artificial intelligence"))
                .andExpect(jsonPath("$.updatedAt").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        List<String> original = JsonPath.read(originalJson, "$.interests");

        // Validation failures never mutate the profile.
        mockMvc.perform(put("/api/profile").contentType(MediaType.APPLICATION_JSON).content("{\"interests\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_interests"));
        mockMvc.perform(put("/api/profile").contentType(MediaType.APPLICATION_JSON).content("{\"interests\":\"not-an-array\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("malformed_request"));
        mockMvc.perform(put("/api/profile").contentType(MediaType.APPLICATION_JSON).content("not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("malformed_request"));

        // Semantically identical interests (trim + case + duplicates) are a no-op.
        mockMvc.perform(put("/api/profile").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"interests\":[\"  Artificial Intelligence  \",\"WORLD AFFAIRS\",\"world affairs\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(false))
                .andExpect(jsonPath("$.profile.interests[0]").value("artificial intelligence"))
                .andExpect(jsonPath("$.review.attempted").value(0));

        try {
            String updated = "{\"interests\":[\"space exploration\",\"artificial intelligence\",\"space exploration\"]}";
            mockMvc.perform(put("/api/profile").contentType(MediaType.APPLICATION_JSON).content(updated))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.changed").value(true))
                    .andExpect(jsonPath("$.profile.interests", hasSize(2)))
                    .andExpect(jsonPath("$.profile.interests[0]").value("space exploration"))
                    .andExpect(jsonPath("$.profile.interests[1]").value("artificial intelligence"))
                    .andExpect(jsonPath("$.review.attempted").isNumber())
                    .andExpect(jsonPath("$.review.reviewed").isNumber())
                    .andExpect(jsonPath("$.review.failed").isNumber())
                    .andExpect(jsonPath("$.review.fallbackUsed").isNumber());

            mockMvc.perform(get("/api/profile"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.interests[0]").value("space exploration"));
        } finally {
            String restore = "{\"interests\":[\"artificial intelligence\",\"world affairs\"]}";
            mockMvc.perform(put("/api/profile").contentType(MediaType.APPLICATION_JSON).content(restore))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(get("/api/profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.interests", hasSize(original.size())));
    }

    @Test
    void returnsStructuredErrorsForUnknownRoutesAndUnsupportedMethods() throws Exception {
        mockMvc.perform(get("/api/does-not-exist"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("not_found"));
        mockMvc.perform(post("/api/meta"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("method_not_allowed"));
    }
}
