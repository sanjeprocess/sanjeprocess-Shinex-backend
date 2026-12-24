package com.hsb.hris.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.hsb.hris.security.BusinessCenterScope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Super Admin approvals (TBL_T_Approval_Request). Changes that affect salary - statutory holidays,
 * employee basic salary, addition / deduction types - made by any other role are saved here as a
 * PENDING request instead of being applied. A Super Admin's own changes are applied directly.
 */
@Service
public class ApprovalService {

    public static final String STAT_HOLIDAY_SAVE = "STAT_HOLIDAY_SAVE";
    public static final String STAT_HOLIDAY_DELETE = "STAT_HOLIDAY_DELETE";
    public static final String EMPLOYEE_SALARY = "EMPLOYEE_SALARY";
    public static final String ADDITION_TYPE_SAVE = "ADDITION_TYPE_SAVE";
    public static final String ADDITION_TYPE_DELETE = "ADDITION_TYPE_DELETE";
    public static final String DEDUCTION_TYPE_SAVE = "DEDUCTION_TYPE_SAVE";
    public static final String DEDUCTION_TYPE_DELETE = "DEDUCTION_TYPE_DELETE";

    private static final String COLS = "Request_ID, Request_Type, Entity_Key, Title, Details, Payload, Requested_By, Requested_Role, " +
            "Business_Center, Requested_At, Status, Decided_By, Decided_At, Decision_Note";
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private static ApprovalService instance;
    private final JdbcTemplate jdbc;

    public ApprovalService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        instance = this;
    }

    public static ApprovalService get() { return instance; }

    /** Thrown after a change is queued; answered as 202 Accepted with { pendingApproval, requestId, message, data }. */
    public static class PendingApprovalException extends RuntimeException {
        private final String requestId;
        private final Object data;
        public PendingApprovalException(String requestId, String message, Object data) {
            super(message);
            this.requestId = requestId;
            this.data = data;
        }
        public String getRequestId() { return requestId; }
        public Object getData() { return data; }
    }

    // ---------- who is asking

    public static Authentication auth() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a != null && a.isAuthenticated() && a.getName() != null && !"anonymousUser".equals(a.getName()) ? a : null;
    }

    public static boolean isSuperAdmin() {
        Authentication a = auth();
        return a != null && a.getAuthorities().stream().anyMatch(g -> {
            String r = g.getAuthority() == null ? "" : g.getAuthority();
            return BusinessCenterScope.isSuperAdminRole(r.startsWith("ROLE_") ? r.substring(5) : r);
        });
    }

    /** True for a signed-in user who is not a Super Admin. Without a signed-in user (internal calls) nothing is queued. */
    public static boolean needsApproval() {
        return instance != null && auth() != null && !isSuperAdmin();
    }

    private static String role() {
        Authentication a = auth();
        if (a == null) return "";
        return a.getAuthorities().stream().map(g -> g.getAuthority() == null ? "" : g.getAuthority())
                .filter(r -> r.startsWith("ROLE_")).map(r -> r.substring(5)).findFirst().orElse("");
    }

    // ---------- requests

    /**
     * Saves a pending request and throws {@link PendingApprovalException}. A pending request for the same
     * item (same group and key) is replaced, so the Super Admin only sees the latest change.
     */
    public void submitAndStop(String type, String entityKey, String title, String details, Object payload,
                              String businessCenter, Object responseData) {
        String id = submit(type, entityKey, title, details, payload, businessCenter);
        throw new PendingApprovalException(id, title + " was sent to the Super Admin for approval.", responseData);
    }

    public String submit(String type, String entityKey, String title, String details, Object payload, String businessCenter) {
        String json;
        try {
            json = payload instanceof String s ? s : JSON.writeValueAsString(payload);
        } catch (Exception ex) {
            throw new IllegalArgumentException("The change could not be saved for approval: " + ex.getMessage());
        }
        String key = entityKey == null ? "" : entityKey.trim();
        String group = group(type);
        List<String> same = jdbc.queryForList("SELECT Request_ID FROM dbo.TBL_T_Approval_Request WHERE Status = 'PENDING' " +
                "AND Entity_Key = ? AND Request_Type LIKE ?", String.class, key, group + "%");
        String id = same.isEmpty() ? UUID.randomUUID().toString() : same.get(0);
        for (int i = 1; i < same.size(); i++) jdbc.update("DELETE FROM dbo.TBL_T_Approval_Request WHERE Request_ID = ?", same.get(i));
        Authentication a = auth();
        String user = a == null ? "" : a.getName();
        String now = LocalDateTime.now().format(TS);
        if (same.isEmpty()) {
            jdbc.update("INSERT INTO dbo.TBL_T_Approval_Request (" + COLS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', NULL, NULL, NULL)",
                    id, type, key, cut(title, 200), cut(details, 1000), json, cut(user, 50), cut(role(), 30), cut(businessCenter, 100), now);
        } else {
            jdbc.update("UPDATE dbo.TBL_T_Approval_Request SET Request_Type = ?, Title = ?, Details = ?, Payload = ?, Requested_By = ?, " +
                            "Requested_Role = ?, Business_Center = ?, Requested_At = ? WHERE Request_ID = ?",
                    type, cut(title, 200), cut(details, 1000), json, cut(user, 50), cut(role(), 30), cut(businessCenter, 100), now, id);
        }
        return id;
    }

    /** STAT_HOLIDAY_SAVE and STAT_HOLIDAY_DELETE share the group STAT_HOLIDAY, and so on. */
    static String group(String type) {
        if (type == null) return "";
        int cut = type.lastIndexOf('_');
        return type.endsWith("_SAVE") || type.endsWith("_DELETE") ? type.substring(0, cut) : type;
    }

    /** Super Admin: every request; others: their own. status null or "ALL" for every status. */
    public List<Map<String, Object>> list(String status, boolean everyone, String user) {
        StringBuilder sql = new StringBuilder("SELECT " + COLS + " FROM dbo.TBL_T_Approval_Request WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            sql.append(" AND Status = ?");
            args.add(status.trim().toUpperCase());
        }
        if (!everyone) {
            sql.append(" AND Requested_By = ?");
            args.add(user == null ? "" : user);
        }
        sql.append(" ORDER BY Requested_At DESC");
        return jdbc.query(sql.toString(), (rs, n) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", rs.getString(1));
            m.put("type", rs.getString(2));
            m.put("entityKey", rs.getString(3));
            m.put("title", rs.getString(4));
            m.put("details", rs.getString(5));
            m.put("payload", rs.getString(6));
            m.put("requestedBy", rs.getString(7));
            m.put("requestedRole", rs.getString(8));
            m.put("businessCenter", rs.getString(9));
            m.put("requestedAt", rs.getString(10));
            m.put("status", rs.getString(11));
            m.put("decidedBy", rs.getString(12));
            m.put("decidedAt", rs.getString(13));
            m.put("note", rs.getString(14));
            return m;
        }, args.toArray());
    }

    public Optional<Map<String, Object>> find(String id) {
        return list("ALL", true, null).stream().filter(r -> Objects.equals(r.get("id"), id)).findFirst();
    }

    public void decide(String id, String status, String note) {
        Authentication a = auth();
        jdbc.update("UPDATE dbo.TBL_T_Approval_Request SET Status = ?, Decided_By = ?, Decided_At = ?, Decision_Note = ? WHERE Request_ID = ?",
                status, a == null ? "" : cut(a.getName(), 50), LocalDateTime.now().format(TS), cut(note, 500), id);
    }

    private static String cut(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    /** "Value 100 -> 150, Add to EPF N -> Y" from the fields that differ. */
    public static String changes(Object before, Object after, Map<String, String> labels) {
        Map<?, ?> b = before == null ? Map.of() : JSON.convertValue(before, Map.class);
        Map<?, ?> n = after == null ? Map.of() : JSON.convertValue(after, Map.class);
        List<String> parts = new ArrayList<>();
        labels.forEach((field, label) -> {
            Object x = b.get(field), y = n.get(field);
            String xs = x == null ? "" : String.valueOf(x), ys = y == null ? "" : String.valueOf(y);
            if (before == null) {
                if (!ys.isEmpty()) parts.add(label + " " + ys);
            } else if (!xs.equals(ys)) {
                parts.add(label + " " + (xs.isEmpty() ? "-" : xs) + " -> " + (ys.isEmpty() ? "-" : ys));
            }
        });
        return parts.isEmpty() ? "No value change" : String.join(", ", parts);
    }
}
