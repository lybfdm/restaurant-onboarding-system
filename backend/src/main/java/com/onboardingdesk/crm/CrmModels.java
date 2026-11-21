package com.onboardingdesk.crm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * The CRM's records, as API.md describes them. Only the fields this app reads are mapped; unknown fields are ignored,
 * so the CRM can add fields without breaking us.
 */
public final class CrmModels {
    private CrmModels() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Person(String id, String name) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Owner(String id, String name, String type) {
        public boolean isQueue() {
            return !"user".equals(type);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AccountRef(String id, String name) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Case(
            String id,
            String number,
            String status,
            @JsonProperty("isClosed") boolean closed,
            String createdAt,
            AccountRef account,
            String dealId,
            Owner owner,
            int version,
            Person lastModifiedBy,
            String lastModifiedAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Contact(String id, String name, String email, String phone, String role) {
        /** Deliberately hides email and phone so a stray log line can't print them. */
        @Override
        public String toString() {
            return "Contact[id=" + id + ", role=" + role + "]";
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Account(String id, String name, String restaurantId, String city, List<Contact> contacts) {
        @Override
        public String toString() {
            return "Account[id=" + id + ", contacts=" + (contacts == null ? 0 : contacts.size()) + "]";
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LineItem(String product, Integer quantity) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Deal(String id, String accountId, String name, String taxRate, List<LineItem> lineItems) {
        /** Deliberately hides taxRate: it is free text typed by a person and must stay out of logs. */
        @Override
        public String toString() {
            return "Deal[id=" + id + ", lineItems=" + (lineItems == null ? 0 : lineItems.size()) + "]";
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Task(
            String id,
            String caseId,
            String subject,
            String status,
            String dueDate,
            String createdAt,
            String completedAt,
            int version,
            Person lastModifiedBy,
            String lastModifiedAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record User(String id, String name, String email, boolean active) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Page<T>(List<T> records, Integer totalSize, String nextCursor) {
    }
}
