package uk.ac.kcl.medtraj.common.pipeline;

/** Kafka topics used by the data pipeline. */
public final class Topics {

    /** One message per note that needs (re-)extraction. Keyed by patient id to keep a patient's notes ordered. */
    public static final String DOCUMENTS_INGESTED = "medtraj.documents.ingested";

    /** Progress and outcome events emitted by pipeline workers; consumed by the API to track jobs. */
    public static final String PIPELINE_EVENTS = "medtraj.pipeline.events";

    private Topics() {
    }
}
