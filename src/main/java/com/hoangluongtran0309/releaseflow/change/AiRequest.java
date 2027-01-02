package com.hoangluongtran0309.releaseflow.change;

import tools.jackson.databind.node.ObjectNode;

/**
 * What one request asks the configured provider: the system prompt, the user message, and the
 * schema its answer must match. Everything else a request carries, its model, its temperature, its
 * output limit, and where the schema goes, is the provider's (ADR-0049).
 */
public record AiRequest(String system, String user, String schemaName, ObjectNode schema) {
}
