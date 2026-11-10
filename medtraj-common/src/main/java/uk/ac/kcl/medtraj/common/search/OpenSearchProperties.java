package uk.ac.kcl.medtraj.common.search;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Connection settings for the OpenSearch cluster that is the primary clinical data store.
 *
 * @param url         base URL, e.g. http://opensearch:9200
 * @param username    optional basic-auth user (when the security plugin is enabled)
 * @param password    optional basic-auth password
 * @param indexPrefix prefix for all MedTrajectory indices
 */
@ConfigurationProperties(prefix = "medtraj.opensearch")
public record OpenSearchProperties(@DefaultValue("http://localhost:9200") String url,
                                   String username,
                                   String password,
                                   @DefaultValue("medtraj") String indexPrefix) {
}
