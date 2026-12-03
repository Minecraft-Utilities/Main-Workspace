package xyz.mcutils.backend.event;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventPayloadTest {
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

    @Test
    void everyKindRoundTripsThroughJson() throws Exception {
        List<EventPayload> payloads = List.of(
                new EventPayload.SkinPayload(42, null),
                new EventPayload.SkinPayload(42, 7L),
                new EventPayload.CapePayload(5L, null),
                new EventPayload.CapePayload(null, 5L),
                new EventPayload.NamePayload("Notch", true),
                new EventPayload.NamePayload("123", false));

        for (EventPayload payload : payloads) {
            String json = JSON_MAPPER.writeValueAsString(payload);
            assertEquals(payload, JSON_MAPPER.readValue(json, payload.kind().payloadType()));
        }
    }

    @Test
    void nullKeysAreStillWrittenWhenTheMapperOmitsNulls() throws Exception {
        JsonMapper omittingNulls = JsonMapper.builder()
                .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(
                        com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL))
                .build();

        assertTrue(omittingNulls.writeValueAsString(new EventPayload.SkinPayload(1, null)).contains("\"previousSkinId\":null"));
    }

    @Test
    void kindCodesAreStable() {
        assertEquals(1, EventKind.SKIN.code());
        assertEquals(2, EventKind.CAPE.code());
        assertEquals(3, EventKind.NAME.code());
    }

    @Test
    void sqlNameDoesNotDependOnTheDefaultLocale() {
        java.util.Locale previous = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"));
            assertEquals("skin", EventKind.SKIN.sqlName());
            assertEquals("cape", EventKind.CAPE.sqlName());
            assertEquals("name", EventKind.NAME.sqlName());
        } finally {
            java.util.Locale.setDefault(previous);
        }
    }
}
