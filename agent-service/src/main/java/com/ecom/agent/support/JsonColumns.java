package com.ecom.agent.support;

import java.util.List;
import java.util.Map;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores small maps and lists in MySQL JSON columns (for example a product's key specifications). Used with
 * {@code @Convert(converter = ...)} on an entity field.
 */
public final class JsonColumns {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private JsonColumns() {
    }

    /** {@code Map<String, String>} as a JSON object, e.g. {"Connectivity": "Bluetooth 5.3"}. */
    @Converter
    public static class TextMap implements AttributeConverter<Map<String, String>, String> {

        @Override
        public String convertToDatabaseColumn(Map<String, String> value) {
            return JSON.writeValueAsString(value == null ? Map.of() : value);
        }

        @Override
        public Map<String, String> convertToEntityAttribute(String column) {
            return column == null ? Map.of() : JSON.readValue(column, new TypeReference<Map<String, String>>() {
            });
        }
    }

    /** {@code List<String>} as a JSON array. */
    @Converter
    public static class TextList implements AttributeConverter<List<String>, String> {

        @Override
        public String convertToDatabaseColumn(List<String> value) {
            return JSON.writeValueAsString(value == null ? List.of() : value);
        }

        @Override
        public List<String> convertToEntityAttribute(String column) {
            return column == null ? List.of() : JSON.readValue(column, new TypeReference<List<String>>() {
            });
        }
    }
}
