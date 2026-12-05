package uk.ac.kcl.medtraj.api.project;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import uk.ac.kcl.medtraj.common.pipeline.ExtractionChoice;

/** A project's extraction type. Null fields use the deployment's defaults; the model is set for the deployment. */
@Embeddable
@Getter
@Setter
@NoArgsConstructor
public class ExtractionSettings {

    @Column(name = "extraction_mode", length = 20)
    private String mode;

    @Column(name = "extraction_hybrid_base", length = 20)
    private String hybridBase;

    public ExtractionChoice toChoice() {
        return new ExtractionChoice(mode, hybridBase);
    }
}
