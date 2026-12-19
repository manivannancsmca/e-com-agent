package com.ecom.agent.escalation;

import java.time.Instant;
import java.util.List;

import com.ecom.agent.memory.StoredMessage;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * One message of the chat copy kept with an escalation, for the supervisor who answers the case.
 *
 * @param role {@link #CUSTOMER} or {@link #ASSISTANT}
 * @param text the message as written. Customer text is untrusted: shown to staff, never acted on.
 */
public record ChatLine(String role, String text, Instant sentAt) {

    public static final String CUSTOMER = "CUSTOMER";
    public static final String ASSISTANT = "ASSISTANT";

    /** Longest text kept per message: a customer message has at most 2,000 characters, answers are short. */
    static final int MAX_TEXT = 4000;

    static ChatLine customer(String text, Instant sentAt) {
        return new ChatLine(CUSTOMER, cut(text), sentAt);
    }

    static ChatLine from(StoredMessage message) {
        String role = StoredMessage.USER.equals(message.role()) ? CUSTOMER : ASSISTANT;
        return new ChatLine(role, cut(message.text()), message.at());
    }

    private static String cut(String text) {
        return text == null || text.length() <= MAX_TEXT ? text : text.substring(0, MAX_TEXT);
    }

    /** Stores the chat copy in the JSON column {@code escalations.conversation}. */
    @Converter
    public static class ListConverter implements AttributeConverter<List<ChatLine>, String> {

        private static final JsonMapper JSON = JsonMapper.builder().build();

        @Override
        public String convertToDatabaseColumn(List<ChatLine> value) {
            return value == null ? null : JSON.writeValueAsString(value);
        }

        @Override
        public List<ChatLine> convertToEntityAttribute(String column) {
            return column == null ? List.of() : JSON.readValue(column, new TypeReference<List<ChatLine>>() {
            });
        }
    }
}
