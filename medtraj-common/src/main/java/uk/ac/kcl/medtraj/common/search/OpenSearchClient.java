package uk.ac.kcl.medtraj.common.search;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Thin client over the OpenSearch REST API. Using the HTTP/JSON API directly keeps the
 * services independent of client-library versions and makes every query visible and
 * reviewable in code.
 */
@Slf4j
@Component
public class OpenSearchClient {

    private static final MediaType NDJSON = MediaType.parseMediaType("application/x-ndjson");

    private final RestClient http;
    private final ObjectMapper mapper;

    public OpenSearchClient(OpenSearchProperties props, ObjectMapper mapper, RestClient.Builder builder) {
        this.mapper = mapper;
        RestClient.Builder b = builder.clone().baseUrl(props.url());
        if (StringUtils.hasText(props.username())) {
            b = b.defaultHeaders(h -> h.setBasicAuth(props.username(), props.password()));
        }
        this.http = b.build();
    }

    public ObjectMapper mapper() {
        return mapper;
    }

    public ObjectNode object() {
        return mapper.createObjectNode();
    }

    public JsonNode send(HttpMethod method, String path, Object body) {
        RestClient.RequestBodySpec spec = http.method(method).uri(path);
        if (body != null) {
            spec = spec.contentType(MediaType.APPLICATION_JSON).body(toJson(body));
        }
        String response = spec.retrieve().body(String.class);
        return readTree(response);
    }

    public JsonNode get(String path) {
        return send(HttpMethod.GET, path, null);
    }

    public JsonNode post(String path, Object body) {
        return send(HttpMethod.POST, path, body);
    }

    public JsonNode put(String path, Object body) {
        return send(HttpMethod.PUT, path, body);
    }

    /** GET returning null on 404. */
    public JsonNode getOrNull(String path) {
        try {
            return get(path);
        } catch (HttpClientErrorException.NotFound e) {
            return null;
        }
    }

    public boolean exists(String index) {
        Boolean ok = http.head().uri("/" + index)
                .exchange((request, response) -> response.getStatusCode().is2xxSuccessful());
        return Boolean.TRUE.equals(ok);
    }

    /** Executes a _bulk request; logs the first error and returns the ids of failed items. */
    public List<String> bulk(String ndjson, boolean refresh) {
        if (ndjson.isEmpty()) return List.of();
        String path = "/_bulk" + (refresh ? "?refresh=wait_for" : "");
        String response = http.post().uri(path).contentType(NDJSON).body(ndjson).retrieve().body(String.class);
        JsonNode res = readTree(response);
        if (!res.path("errors").asBoolean(false)) return List.of();
        List<String> failed = new ArrayList<>();
        for (JsonNode item : res.path("items")) {
            JsonNode op = item.elements().next();
            if (op.has("error")) {
                if (failed.isEmpty()) log.warn("Bulk item failed: {}", op.path("error"));
                failed.add(op.path("_id").asText());
            }
        }
        return failed;
    }

    public String bulkIndexLine(String index, String id, Object doc) {
        ObjectNode action = mapper.createObjectNode();
        action.putObject("index").put("_index", index).put("_id", id);
        return toJson(action) + "\n" + toJson(doc) + "\n";
    }

    public long count(String index, JsonNode query) {
        ObjectNode body = mapper.createObjectNode();
        body.set("query", query);
        return post("/" + index + "/_count", body).path("count").asLong();
    }

    public long deleteByQuery(String index, JsonNode query) {
        ObjectNode body = mapper.createObjectNode();
        body.set("query", query);
        return post("/" + index + "/_delete_by_query?conflicts=proceed&refresh=true", body).path("deleted").asLong();
    }

    /**
     * Iterates every hit matching a query using search_after paging.
     *
     * @param sortFields fields whose combination is unique per document (last one must be unique)
     * @param sourceIncludes optional _source include list (null for all)
     */
    public void scan(String index, JsonNode query, List<String> sortFields, List<String> sourceIncludes,
                     int pageSize, Consumer<JsonNode> hitConsumer) {
        ObjectNode body = mapper.createObjectNode();
        body.set("query", query);
        body.put("size", pageSize);
        body.put("track_total_hits", false);
        ArrayNode sort = body.putArray("sort");
        for (String f : sortFields) sort.addObject().put(f, "asc");
        if (sourceIncludes != null) {
            ArrayNode inc = body.putArray("_source");
            sourceIncludes.forEach(inc::add);
        }
        JsonNode searchAfter = null;
        while (true) {
            if (searchAfter != null) body.set("search_after", searchAfter);
            JsonNode res = post("/" + index + "/_search", body);
            JsonNode hits = res.path("hits").path("hits");
            if (!hits.isArray() || hits.isEmpty()) break;
            for (JsonNode hit : hits) hitConsumer.accept(hit);
            if (hits.size() < pageSize) break;
            searchAfter = hits.get(hits.size() - 1).path("sort");
        }
    }

    /**
     * Pages through a composite aggregation and passes every bucket to the consumer.
     *
     * @param composite the composite aggregation definition (sources, aggregations, size)
     */
    public void compositeBuckets(String index, JsonNode query, ObjectNode composite, Consumer<JsonNode> bucketConsumer) {
        JsonNode after = null;
        while (true) {
            ObjectNode body = mapper.createObjectNode();
            body.put("size", 0);
            body.set("query", query);
            ObjectNode agg = body.putObject("aggs").putObject("by");
            ObjectNode comp = composite.deepCopy();
            if (after != null) ((ObjectNode) comp.get("composite")).set("after", after);
            agg.setAll(comp);
            JsonNode res = post("/" + index + "/_search", body);
            JsonNode by = res.path("aggregations").path("by");
            JsonNode buckets = by.path("buckets");
            if (!buckets.isArray() || buckets.isEmpty()) break;
            buckets.forEach(bucketConsumer);
            after = by.get("after_key");
            if (after == null || after.isNull()) break;
        }
    }

    public String toJson(Object o) {
        if (o instanceof String s) return s;
        try {
            return mapper.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialise OpenSearch request", e);
        }
    }

    public JsonNode readTree(String json) {
        try {
            return json == null || json.isBlank() ? mapper.createObjectNode() : mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid JSON from OpenSearch", e);
        }
    }

    public <T> T convert(JsonNode node, Class<T> type) {
        return mapper.convertValue(node, type);
    }
}
