package uk.ac.kcl.medtraj.api.fhir;

import ca.uhn.fhir.context.support.DefaultProfileValidationSupport;
import ca.uhn.fhir.validation.FhirValidator;
import ca.uhn.fhir.validation.ResultSeverityEnum;
import ca.uhn.fhir.validation.SingleValidationMessage;
import org.hl7.fhir.common.hapi.validation.support.CommonCodeSystemsTerminologyService;
import org.hl7.fhir.common.hapi.validation.support.InMemoryTerminologyServerValidationSupport;
import org.hl7.fhir.common.hapi.validation.support.PrePopulatedValidationSupport;
import org.hl7.fhir.common.hapi.validation.support.ValidationSupportChain;
import org.hl7.fhir.common.hapi.validation.validator.FhirInstanceValidator;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.r4.model.CodeSystem;
import org.hl7.fhir.r4.model.MetadataResource;
import org.hl7.fhir.r4.model.ValueSet;

import java.util.List;

/** Validates against the core FHIR R4 specification, offline, knowing MedTrajectory's own CodeSystems. */
final class R4Validator {

    private final FhirValidator validator;

    R4Validator(List<MetadataResource> terminology) {
        var ctx = FhirSupport.context();
        PrePopulatedValidationSupport ours = new PrePopulatedValidationSupport(ctx);
        for (MetadataResource r : terminology) {
            if (r instanceof CodeSystem cs) ours.addCodeSystem(cs);
            if (r instanceof ValueSet vs) ours.addValueSet(vs);
        }
        ValidationSupportChain chain = new ValidationSupportChain(new DefaultProfileValidationSupport(ctx), ours,
                new InMemoryTerminologyServerValidationSupport(ctx), new CommonCodeSystemsTerminologyService(ctx));
        FhirInstanceValidator module = new FhirInstanceValidator(chain);
        module.setAnyExtensionsAllowed(false);
        validator = ctx.newValidator().registerValidatorModule(module);
    }

    /** Error and fatal messages only (unknown external code systems such as HPO give warnings, not errors). */
    List<String> errors(IBaseResource r) {
        return validator.validateWithResult(r).getMessages().stream()
                .filter(m -> m.getSeverity().ordinal() >= ResultSeverityEnum.ERROR.ordinal())
                .map(SingleValidationMessage::toString).toList();
    }
}
