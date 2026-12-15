package uk.ac.kcl.medtraj.common.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Collection;

/** Small builders for the OpenSearch query DSL. Every query is scoped to one project. */
public final class Queries {

    private static final JsonNodeFactory F = JsonNodeFactory.instance;

    private Queries() {
    }

    /** bool/filter query builder. */
    public static final class Bool {
        private final ObjectNode root = F.objectNode();
        private final ArrayNode filter;
        private ArrayNode must;
        private ArrayNode mustNot;

        private Bool() {
            filter = root.putObject("bool").putArray("filter");
        }

        public Bool term(String field, Object value) {
            if (value == null) return this;
            filter.addObject().putObject("term").put(field, value.toString());
            return this;
        }

        public Bool terms(String field, Collection<String> values) {
            ArrayNode arr = filter.addObject().putObject("terms").putArray(field);
            values.forEach(arr::add);
            return this;
        }

        public Bool notTerm(String field, Object value) {
            if (value == null) return this;
            if (mustNot == null) mustNot = ((ObjectNode) root.get("bool")).putArray("must_not");
            mustNot.addObject().putObject("term").put(field, value.toString());
            return this;
        }

        public Bool exists(String field) {
            filter.addObject().putObject("exists").put("field", field);
            return this;
        }

        public Bool match(String field, String text) {
            if (text == null || text.isBlank()) return this;
            if (must == null) must = ((ObjectNode) root.get("bool")).putArray("must");
            ObjectNode m = must.addObject().putObject("match").putObject(field);
            m.put("query", text);
            m.put("operator", "and");
            return this;
        }

        public Bool prefix(String field, String value) {
            if (value == null || value.isBlank()) return this;
            filter.addObject().putObject("prefix").putObject(field).put("value", value).put("case_insensitive", true);
            return this;
        }

        /** A wildcard on a keyword field ("*" any characters, "?" one). */
        public Bool wildcard(String field, String pattern) {
            filter.addObject().put("wildcard", wildcardClause(field, pattern));
            return this;
        }

        /** Matches if any of the given clauses matches (each built with {@link Queries#termClause} etc.). */
        public Bool anyOf(ObjectNode... clauses) {
            ObjectNode bool = filter.addObject().putObject("bool");
            ArrayNode should = bool.putArray("should");
            for (ObjectNode c : clauses) should.add(c);
            bool.put("minimum_should_match", 1);
            return this;
        }

        public ObjectNode build() {
            return root;
        }
    }

    public static ObjectNode termClause(String field, Object value) {
        ObjectNode n = F.objectNode();
        n.putObject("term").put(field, value.toString());
        return n;
    }

    public static ObjectNode wildcardClause(String field, String pattern) {
        ObjectNode n = F.objectNode();
        n.putObject(field).put("value", pattern);
        return n;
    }

    public static ObjectNode wildcardQuery(String field, String pattern) {
        ObjectNode n = F.objectNode();
        n.set("wildcard", wildcardClause(field, pattern));
        return n;
    }

    public static Bool project(Object projectId) {
        return new Bool().term("projectId", projectId);
    }

    public static ObjectNode copy(JsonNode n, ObjectMapper m) {
        return (ObjectNode) m.valueToTree(n);
    }
}
