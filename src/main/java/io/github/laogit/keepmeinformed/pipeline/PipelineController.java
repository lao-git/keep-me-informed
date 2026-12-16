package io.github.laogit.keepmeinformed.pipeline;

import io.github.laogit.keepmeinformed.web.error.ApiException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ingestion")
public class PipelineController {

    private final NewsPipelineService pipelineService;

    public PipelineController(NewsPipelineService pipelineService) {
        this.pipelineService = pipelineService;
    }

    /**
     * Fetches every active feed and reviews pending articles. Synchronous so the
     * dashboard can show the outcome immediately.
     */
    @PostMapping("/run")
    public PipelineReport run() {
        return pipelineService.runIfIdle().orElseThrow(() -> ApiException.conflict(
                "ingestion_in_progress", "A feed refresh is already running. Try again in a moment."));
    }
}
