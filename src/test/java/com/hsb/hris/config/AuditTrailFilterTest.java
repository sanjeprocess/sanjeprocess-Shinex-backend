package com.hsb.hris.config;

import com.hsb.hris.entity.AuditLog;
import com.hsb.hris.entity.LoginUser;
import com.hsb.hris.repository.AuditLogRepository;
import com.hsb.hris.repository.LoginUserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** System audit trail: every successful add / edit / delete is recorded with the user, role and business center. */
class AuditTrailFilterTest {

    private final AuditLogRepository audit = mock(AuditLogRepository.class);
    private final LoginUserRepository users = mock(LoginUserRepository.class);
    private final AuditTrailFilter filter = new AuditTrailFilter(audit, users);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    private void signIn(String login, String role, String fullName, String center) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                login, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
        if (fullName != null) {
            LoginUser user = new LoginUser();
            user.setLoginName(login);
            user.setFullName(fullName);
            user.setClientBusinessCode(center);
            when(users.findByLoginName(login)).thenReturn(Optional.of(user));
        }
    }

    private AuditLog run(MockHttpServletRequest request, int status) throws Exception {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) throws java.io.IOException {
                req.getInputStream().readAllBytes();   // the controller reads the body
                ((MockHttpServletResponse) res).setStatus(status);
            }
        });
        ArgumentCaptor<AuditLog> saved = ArgumentCaptor.forClass(AuditLog.class);
        verify(audit, atMostOnce()).save(saved.capture());
        return saved.getAllValues().isEmpty() ? null : saved.getValue();
    }

    private static MockHttpServletRequest request(String method, String uri, String json) {
        MockHttpServletRequest r = new MockHttpServletRequest(method, uri);
        if (json != null) {
            r.setContentType("application/json");
            r.setContent(json.getBytes(StandardCharsets.UTF_8));
        }
        return r;
    }

    @Test
    void adminRemovingAPlantIsRecordedForTheSuperAdmin() throws Exception {
        signIn("kamal", "ADMIN", "Kamal Perera", "B001");
        MockHttpServletRequest r = request("DELETE", "/api/customers/130013", null);
        r.setAttribute("hsb.bc.code", "B001");

        AuditLog log = run(r, 204);

        assertEquals("DELETE", log.getAction());
        assertEquals("PLANT", log.getModule());
        assertEquals("130013", log.getEntityId());
        assertEquals("Kamal Perera", log.getPerformedBy());
        assertEquals("kamal", log.getLoginName());
        assertEquals("ADMIN", log.getUserRole());
        assertEquals("B001", log.getBusinessCenter());
        assertEquals("Removed plant 130013", log.getDetails());
    }

    @Test
    void superAdminAddingAnEmployeeTakesTheEmployeesCenter() throws Exception {
        signIn("superadmin", "SUPERADMIN", null, null);

        AuditLog log = run(request("POST", "/api/employees", "{\"epfNo\":\"E5\",\"firstName\":\"Nimal\",\"businessCenter\":\"B002\",\"nicNo\":\"900000000V\"}"), 200);

        assertEquals("CREATE", log.getAction());
        assertEquals("EMPLOYEE", log.getModule());
        assertEquals("E5", log.getEntityId());
        assertEquals("Super Admin", log.getPerformedBy());
        assertEquals("SUPERADMIN", log.getUserRole());
        assertEquals("B002", log.getBusinessCenter());
        assertEquals("Added employee E5 - Nimal", log.getDetails());   // no NIC or other personal data
    }

    @Test
    void bulkAttendanceSaveIsOneEntryWithTheRowCount() throws Exception {
        signIn("kamal", "ADMIN", "Kamal Perera", "B001");
        MockHttpServletRequest r = request("POST", "/api/attendance/bulk",
                "[{\"epfNo\":\"E73\",\"businessCenter\":\"B001\"},{\"epfNo\":\"E74\"},{\"epfNo\":\"E79\"}]");
        r.setAttribute("hsb.bc.code", "B001");

        AuditLog log = run(r, 200);

        assertEquals("ATTENDANCE", log.getModule());
        assertEquals("Added attendance (bulk) E73 [3 rows]", log.getDetails());
    }

    @Test
    void masterPathsAndEditsAreNamedTheSame() throws Exception {
        signIn("kamal", "ADMIN", "Kamal Perera", "B001");

        AuditLog log = run(request("PUT", "/api/master/plants/130013", "{\"code\":\"130013\",\"name\":\"Ridigama\"}"), 200);

        assertEquals("UPDATE", log.getAction());
        assertEquals("PLANT", log.getModule());
        assertEquals("Updated plant 130013 - Ridigama", log.getDetails());
        assertEquals("B001", log.getBusinessCenter());   // the admin's own center
    }

    @Test
    void failedRequestsAndReadsAreNotRecorded() throws Exception {
        signIn("kamal", "ADMIN", "Kamal Perera", "B001");
        run(request("DELETE", "/api/customers/130013", null), 403);
        verify(audit, never()).save(any());

        MockHttpServletRequest get = request("GET", "/api/customers", null);
        filter.doFilter(get, new MockHttpServletResponse(), new MockFilterChain());
        verify(audit, never()).save(any());
    }
}
