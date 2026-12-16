package io.github.laogit.keepmeinformed.review;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ReviewController.class)
class ReviewControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ReviewService reviewService;

    @Test
    void rerunCallsReviewAllAndReturnsTheReport() throws Exception {
        when(reviewService.reviewAll()).thenReturn(new ReviewReport(5, 3, 2, 1));

        mockMvc.perform(post("/api/reviews/rerun"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.attempted").value(5))
                .andExpect(jsonPath("$.reviewed").value(3))
                .andExpect(jsonPath("$.failed").value(2))
                .andExpect(jsonPath("$.fallbackUsed").value(1));

        verify(reviewService).reviewAll();
        verify(reviewService, never()).reviewPending();
    }

    @Test
    void rerunNeedsNoRequestBodyAndAcceptsAnEmptyOne() throws Exception {
        when(reviewService.reviewAll()).thenReturn(ReviewReport.empty());

        mockMvc.perform(post("/api/reviews/rerun").contentType(MediaType.APPLICATION_JSON).content(""))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.attempted").value(0))
                .andExpect(jsonPath("$.reviewed").value(0))
                .andExpect(jsonPath("$.failed").value(0))
                .andExpect(jsonPath("$.fallbackUsed").value(0));

        verify(reviewService).reviewAll();
    }
}
