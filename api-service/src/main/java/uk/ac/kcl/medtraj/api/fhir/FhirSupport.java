package uk.ac.kcl.medtraj.api.fhir;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.parser.IParser;
import org.hl7.fhir.instance.model.api.IBaseResource;

/** One shared FHIR R4 context (building it is expensive) and JSON serialisation. */
public final class FhirSupport {

    private static volatile FhirContext context;

    private FhirSupport() {
    }

    public static FhirContext context() {
        FhirContext c = context;
        if (c == null) {
            synchronized (FhirSupport.class) {
                if (context == null) context = FhirContext.forR4();
                c = context;
            }
        }
        return c;
    }

    public static String json(IBaseResource r, boolean pretty) {
        IParser p = context().newJsonParser().setPrettyPrint(pretty);
        return p.encodeResourceToString(r);
    }
}
