package com.onboardingdesk.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.onboardingdesk.checklist.ChecklistItem;
import com.onboardingdesk.crm.CrmModels;

import java.util.List;
import java.util.Map;

/** The shapes the API answers with, named as openapi.yaml names them. */
public final class Dtos {
    private Dtos() {
    }

    public record Owner(String id, String name, @JsonProperty("isQueue") boolean isQueue) {
        public static Owner of(CrmModels.Owner o) {
            if (o == null) return new Owner("", "Unknown owner", true);
            return new Owner(o.id(), o.name(), o.isQueue());
        }
    }

    public record User(String id, String name, String email) {
        public static User of(CrmModels.User u) {
            return new User(u.id(), u.name(), u.email());
        }
    }

    public record CaseListItem(String id, String number, String restaurantName, String status, Owner owner,
                               int ageDays, int openTaskCount, int version) {
    }

    public record CaseDetail(String id, String number, String restaurantName, String status, Owner owner, int ageDays,
                             int version, List<ChecklistItem> checklist, List<String> unavailable,
                             String lastModifiedBy, String lastModifiedAt) {
    }

    public record CaseRef(String id, int version, Owner owner) {
    }

    public record ActivityRow(String id, String at, String operator, String action, String caseId,
                              Map<String, Object> before, Map<String, Object> after, String result, String error) {
    }
}
