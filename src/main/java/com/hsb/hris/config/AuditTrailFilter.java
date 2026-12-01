package com.hsb.hris.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hsb.hris.entity.AuditLog;
import com.hsb.hris.entity.LoginUser;
import com.hsb.hris.repository.AuditLogRepository;
import com.hsb.hris.repository.LoginUserRepository;
import com.hsb.hris.security.BusinessCenterScope;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * System audit trail: every successful add, edit and delete through the API is recorded with the signed-in user,
 * their role and business center, so the super admin can review what each admin did (for example a plant removed).
 * Recording never changes or blocks the request itself.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class AuditTrailFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(AuditTrailFilter.class);

    // First path part after /api (and /api/master, /api/transaction) to the module name shown in the audit trail
    private static final Map<String, String> MODULES = new LinkedHashMap<>();
    static {
        MODULES.put("customers", "PLANT");
        MODULES.put("plants", "PLANT");
        MODULES.put("employees", "EMPLOYEE");
        MODULES.put("attendance", "ATTENDANCE");
        MODULES.put("sections", "SECTION");
        MODULES.put("loans", "LOAN");
        MODULES.put("leaves", "LEAVE");
        MODULES.put("leave-types", "LEAVE_TYPE");
        MODULES.put("business-centers", "BUSINESS_CENTER");
        MODULES.put("addition-types", "ADDITION");
        MODULES.put("additions", "ADDITION");
        MODULES.put("transaction-additions", "TRANSACTION_ADDITION");
        MODULES.put("deduction-types", "DEDUCTION");
        MODULES.put("deductions", "DEDUCTION");
        MODULES.put("transaction-deductions", "TRANSACTION_DEDUCTION");
        MODULES.put("deduction-transactions", "DEDUCTION_TRANSACTION");
        MODULES.put("plant-transfers", "PLANT_TRANSFER");
        MODULES.put("statutory-holidays", "STATUTORY_HOLIDAY");
        MODULES.put("admins", "USER");
        MODULES.put("bcards", "BCARD");
        MODULES.put("banks", "BANK");
        MODULES.put("loan-types", "LOAN_TYPE");
        MODULES.put("ot-types", "OT_TYPE");
        MODULES.put("rates", "RATE");
        MODULES.put("process", "PROCESS");
        MODULES.put("salary", "SALARY");
    }

    // Body fields that name the record, in order of preference
    private static final String[] ID_FIELDS = {"epfNo", "empNo", "code", "cusCode", "custCode", "sectionCode", "companyId",
            "holidayDate", "didCode", "addCode", "loginName", "id"};
    private static final String[] NAME_FIELDS = {"name", "cusName", "custName", "sectionName", "companyName", "holidayName",
            "deductionName", "employeeName", "fullName", "firstName"};

    private final AuditLogRepository audit;
    private final LoginUserRepository users;
    private final ObjectMapper mapper = new ObjectMapper();

    public AuditTrailFilter(AuditLogRepository audit, LoginUserRepository users) {
        this.audit = audit;
        this.users = users;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String method = request.getMethod();
        boolean write = "POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method)
                || "PATCH".equalsIgnoreCase(method) || "DELETE".equalsIgnoreCase(method);
        String path = path(request);
        return !write || !path.startsWith("/api/") || path.startsWith("/api/auth") || path.startsWith("/api/audit-logs")
                || path.startsWith("/api/logs") || path.startsWith("/api/reports");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String restricted = BusinessCenterScope.restrictedCode();
        ContentCachingRequestWrapper cached = new ContentCachingRequestWrapper(request);
        chain.doFilter(cached, response);
        if (response.getStatus() >= 400 || auth == null || auth.getName() == null || "anonymousUser".equals(auth.getName())) return;
        try {
            audit.save(entry(cached, auth, restricted));
        } catch (Exception ex) {
            log.warn("Audit trail could not record {} {}: {}", request.getMethod(), path(request), ex.getMessage());
        }
    }

    AuditLog entry(HttpServletRequest request, Authentication auth, String restricted) {
        String path = path(request);
        List<String> parts = new ArrayList<>(List.of(path.substring("/api/".length()).split("/")));
        if (!parts.isEmpty() && ("master".equals(parts.get(0)) || "transaction".equals(parts.get(0)))) parts.remove(0);
        String resource = parts.isEmpty() ? "" : parts.get(0);
        String module = MODULES.getOrDefault(resource, resource.toUpperCase().replace('-', '_'));
        List<String> rest = parts.size() > 1 ? parts.subList(1, parts.size()) : List.of();

        String method = request.getMethod().toUpperCase();
        String action = "DELETE".equals(method) ? "DELETE" : "POST".equals(method) ? "CREATE" : "UPDATE";

        JsonNode body = null;
        if (request instanceof ContentCachingRequestWrapper wrapper && wrapper.getContentAsByteArray().length > 0) {
            try {
                body = mapper.readTree(new String(wrapper.getContentAsByteArray(), StandardCharsets.UTF_8));
            } catch (Exception ignored) {
                // not JSON (file upload and the like)
            }
        }

        // Record id: from the path (customers/130013, attendance/2026/11/E1/2026-11-02), else from the body
        String entityId = String.join("/", rest.stream().filter(p -> !p.isBlank() && !p.matches("[a-z-]+")).toList());
        String subAction = rest.stream().filter(p -> p.matches("[a-z-]+")).findFirst().orElse("");
        JsonNode first = body != null && body.isArray() && body.size() > 0 ? body.get(0) : body;
        if (entityId.isEmpty()) entityId = text(first, ID_FIELDS);
        String name = text(first, NAME_FIELDS);

        StringBuilder details = new StringBuilder();
        details.append(switch (action) { case "CREATE" -> "Added"; case "DELETE" -> "Removed"; default -> "Updated"; })
                .append(' ').append(module.toLowerCase().replace('_', ' '));
        if (!subAction.isEmpty()) details.append(" (").append(subAction.replace('-', ' ')).append(')');
        if (!entityId.isEmpty()) details.append(' ').append(entityId);
        if (!name.isEmpty()) details.append(" - ").append(name);
        if (body != null && body.isArray()) details.append(" [").append(body.size()).append(" rows]");
        String query = request.getQueryString();
        if (query != null && !query.isBlank()) details.append(" (").append(query).append(')');

        String login = auth.getName();
        LoginUser user = users.findByLoginName(login).orElse(null);
        String role = auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .filter(a -> a.startsWith("ROLE_")).map(a -> a.substring(5)).findFirst().orElse("");
        String center = restricted != null ? restricted
                : firstNonBlank(text(first, new String[] {"businessCenter"}), request.getParameter("businessCenter"),
                        user == null ? null : user.getClientBusinessCode());

        AuditLog entry = new AuditLog();
        entry.setPerformedBy(user != null && user.getFullName() != null && !user.getFullName().isBlank()
                ? user.getFullName().trim() : (BusinessCenterScope.isSuperAdminRole(role) ? "Super Admin" : login));
        entry.setLoginName(cut(login, 50));
        entry.setUserRole(cut(role, 30));
        entry.setBusinessCenter(cut(center == null ? "" : center.split(" / ", 2)[0].trim(), 100));
        entry.setAction(action);
        entry.setModule(cut(module, 50));
        entry.setEntityId(cut(entityId.isEmpty() ? "N/A" : entityId, 50));
        entry.setDetails(cut(details.toString(), 1000));
        return entry;
    }

    private static String path(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        return context != null && !context.isEmpty() && uri.startsWith(context) ? uri.substring(context.length()) : uri;
    }

    private static String text(JsonNode node, String[] fields) {
        if (node == null || !node.isObject()) return "";
        for (String f : fields) {
            JsonNode v = node.get(f);
            if (v != null && !v.isNull() && !v.isContainerNode() && !v.asText().isBlank()) return v.asText().trim();
        }
        return "";
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) if (v != null && !v.isBlank() && !"ALL".equalsIgnoreCase(v.trim())) return v.trim();
        return "";
    }

    private static String cut(String value, int max) {
        return value == null ? null : value.length() <= max ? value : value.substring(0, max);
    }
}
