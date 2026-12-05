package uk.ac.kcl.medtraj.api.extraction;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The extraction set-ups projects can choose from (any signed-in user). */
@RestController
@RequestMapping("/api/extraction")
@RequiredArgsConstructor
public class ExtractionOptionsController {

    private final ExtractionOptions options;

    @GetMapping("/options")
    public ExtractionOptions.OptionsDto options() {
        return options.options();
    }
}
