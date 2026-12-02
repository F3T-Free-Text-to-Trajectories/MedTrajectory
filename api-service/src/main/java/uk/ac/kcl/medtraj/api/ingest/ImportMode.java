package uk.ac.kcl.medtraj.api.ingest;

/** What an import does with the project's existing data of the same kind (notes, or medication records). */
public enum ImportMode {
    /**
     * The import becomes the project's complete set: once the new rows have been read and stored, existing rows of
     * the same kind that were not in the import are deleted (notes together with their extracted mentions).
     * If the import fails or yields no valid rows, the existing data is kept.
     */
    REPLACE,
    /** Rows are added; a row whose ID already exists overwrites that note or record. */
    APPEND
}
