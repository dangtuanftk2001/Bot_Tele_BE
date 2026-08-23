package com.botshop.account.converter;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Converter
public class AccountDataJsonConverter implements AttributeConverter<List<String>, String> {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Override
    public String convertToDatabaseColumn(List<String> attribute) {
        if (attribute == null) {
            return null;
        }
        if (attribute.isEmpty()) {
            return "[]";
        }
        try {
            return OBJECT_MAPPER.writeValueAsString(attribute);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Lỗi serialize dữ liệu tài khoản sang JSON", e);
        }
    }

    @Override
    public List<String> convertToEntityAttribute(String dbData) {
        if (dbData == null || dbData.trim().isEmpty()) {
            return new ArrayList<>();
        }
        String trimmed = dbData.trim();
        try {
            JsonNode node = OBJECT_MAPPER.readTree(trimmed);
            if (node.isArray()) {
                List<String> list = new ArrayList<>();
                for (JsonNode item : node) {
                    list.add(item.isTextual() ? item.asText() : (item.isValueNode() ? item.asText() : item.toString()));
                }
                return list;
            } else if (node.isTextual()) {
                return new ArrayList<>(Collections.singletonList(node.asText()));
            } else {
                return new ArrayList<>(Collections.singletonList(node.toString()));
            }
        } catch (Exception e) {
            return new ArrayList<>(Collections.singletonList(trimmed));
        }
    }
}
