package com.noturno.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelCapabilitiesServiceTest {

    private final ModelCapabilitiesService service = new ModelCapabilitiesService(null, null);

    @Test
    void shouldDetectToolSupportHeuristically() {
        assertTrue(service.supportsTools("qwen2.5-coder:7b"));
        assertTrue(service.supportsTools("llama3.1:8b"));
        assertTrue(service.supportsTools("mistral:7b"));
        assertFalse(service.supportsTools("nomic-embed-text"));
        assertFalse(service.supportsTools("gemma2:9b"));
        assertFalse(service.supportsTools(null));
    }

    @Test
    void shouldEstimateContextWindow() {
        assertEquals(32768, service.estimateContext("qwen2.5-coder:7b"));
        assertEquals(131072, service.estimateContext("llama3.1:8b"));
        assertEquals(8192, service.estimateContext("modelo-desconhecido"));
    }

    @Test
    void shouldFallbackToDefaultModelWhenNoTaskConfig() {
        assertEquals("qwen2.5-coder:7b", service.recommendedModel("chat"));
        assertEquals("qwen2.5-coder:7b", service.recommendedModel("plan"));
    }

    @Test
    void shouldDescribeModelWithCapabilities() {
        java.util.Map<String, Object> m = service.describe("qwen2.5-coder:7b");
        assertEquals("qwen2.5-coder:7b", m.get("name"));
        assertEquals(true, m.get("toolsSupported"));
        assertEquals(true, m.get("estimated"));
        assertTrue(String.valueOf(m.get("recommendedFor")).contains("codigo"));
    }
}
