package com.hsb.hris.security;

import com.hsb.hris.dto.AuthDtos;
import com.hsb.hris.entity.LoginUser;
import com.hsb.hris.repository.BusinessCenterRepository;
import com.hsb.hris.repository.EmployeeRepository;
import com.hsb.hris.repository.LoginUserRepository;
import com.hsb.hris.service.auth.impl.AuthServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class SecurityHardeningTest {

    private final LoginUserRepository users = mock(LoginUserRepository.class);
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    private static LoginUser user(String name, String password, String role) {
        LoginUser u = new LoginUser();
        u.setLoginName(name);
        u.setPassword(password);
        u.setRole(role);
        u.setClientBusinessCode("ALL");
        return u;
    }

    private AuthServiceImpl auth() {
        JwtUtil jwt = mock(JwtUtil.class);
        when(jwt.generateToken(anyString(), any())).thenReturn("token");
        return new AuthServiceImpl(users, jwt, encoder, mock(BusinessCenterRepository.class));
    }

    private static AuthDtos.LoginRequest req(String name, String password) {
        AuthDtos.LoginRequest r = new AuthDtos.LoginRequest();
        r.loginName = name;
        r.password = password;
        r.clientBusinessCode = "B001";
        return r;
    }

    @Test
    void fiveWrongPasswordsLockTheAccount() {
        LoginUser u = user("clerk", encoder.encode("right-pass"), "ADMIN");
        when(users.findByLoginName("clerk")).thenReturn(Optional.of(u));
        AuthServiceImpl auth = auth();

        for (int i = 1; i <= 4; i++) assertEquals("Invalid username or password", auth.login(req("clerk", "wrong")).message);
        assertTrue(auth.login(req("clerk", "wrong")).message.startsWith("Too many wrong passwords"));
        // even the right password is refused while locked
        AuthDtos.LoginResponse locked = auth.login(req("clerk", "right-pass"));
        assertNull(locked.token);
        assertTrue(locked.message.startsWith("Too many wrong passwords"));
    }

    @Test
    void rightPasswordClearsTheWrongCount() {
        LoginUser u = user("clerk2", encoder.encode("right-pass"), "ADMIN");
        when(users.findByLoginName("clerk2")).thenReturn(Optional.of(u));
        AuthServiceImpl auth = auth();
        for (int i = 0; i < 4; i++) auth.login(req("clerk2", "wrong"));
        assertEquals("token", auth.login(req("clerk2", "right-pass")).token);
        for (int i = 0; i < 4; i++) assertEquals("Invalid username or password", auth.login(req("clerk2", "wrong")).message);
    }

    @Test
    void oldPlainTextPasswordStillWorksAndIsSavedEncrypted() {
        LoginUser u = user("old", "plain123", "ADMIN");
        when(users.findByLoginName("old")).thenReturn(Optional.of(u));
        AuthServiceImpl auth = auth();

        assertEquals("token", auth.login(req("old", "plain123")).token);
        verify(users).save(u);
        assertTrue(u.getPassword().startsWith("$2"));
        assertTrue(encoder.matches("plain123", u.getPassword()));
        // same password keeps working after it is encrypted
        assertEquals("token", auth.login(req("old", "plain123")).token);
        assertNull(auth.login(req("old", "PLAIN123")).token);
    }

    @Test
    void oldPublicJwtSecretIsNeverUsed() {
        JwtUtil server = new JwtUtil();
        ReflectionTestUtils.setField(server, "secret", "shinex_hris_super_secret_jwt_key_2026_at_least_32_bytes_long");
        ReflectionTestUtils.setField(server, "expirationMs", 3600000L);
        server.init();
        // someone who knows the old public secret makes a SUPERADMIN token
        JwtUtil attacker = new JwtUtil();
        ReflectionTestUtils.setField(attacker, "secret", "shinex_hris_super_secret_jwt_key_2026_at_least_32_bytes_long");
        ReflectionTestUtils.setField(attacker, "expirationMs", 3600000L);
        ReflectionTestUtils.setField(attacker, "key",
                io.jsonwebtoken.security.Keys.hmacShaKeyFor("shinex_hris_super_secret_jwt_key_2026_at_least_32_bytes_long".getBytes()));
        String forged = attacker.generateToken("superadmin", "SUPERADMIN");
        assertFalse(server.validateToken(forged));
        assertTrue(server.validateToken(server.generateToken("superadmin", "SUPERADMIN")));
    }

    @Test
    void privateJwtSecretStillWorks() {
        JwtUtil a = new JwtUtil();
        ReflectionTestUtils.setField(a, "secret", "a-private-secret-that-is-long-enough-1234567890");
        ReflectionTestUtils.setField(a, "expirationMs", 3600000L);
        a.init();
        JwtUtil b = new JwtUtil();
        ReflectionTestUtils.setField(b, "secret", "a-private-secret-that-is-long-enough-1234567890");
        ReflectionTestUtils.setField(b, "expirationMs", 3600000L);
        b.init();
        assertTrue(b.validateToken(a.generateToken("clerk", "ADMIN")));   // same secret on every server: logins kept
    }

    private MockHttpServletResponse request(JwtAuthenticationFilter filter, MockFilterChain chain) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/employees");
        request.setServletPath("/api/employees");
        request.addHeader("Authorization", "Bearer t");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    @Test
    void roleComesFromTheDatabaseNotTheToken() throws Exception {
        JwtUtil jwt = mock(JwtUtil.class);
        when(jwt.validateToken("t")).thenReturn(true);
        when(jwt.getUsername("t")).thenReturn("clerk");
        when(jwt.getRole("t")).thenReturn("SUPERADMIN");          // token says super admin ...
        LoginUser u = user("clerk", "x", "ADMIN");                 // ... the database says ADMIN
        u.setClientBusinessCode("B001");
        when(users.findByLoginName("clerk")).thenReturn(Optional.of(u));
        BusinessCenterScope scope = new BusinessCenterScope(mock(EmployeeRepository.class), mock(BusinessCenterRepository.class), users);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwt, users, scope);

        MockFilterChain chain = new MockFilterChain();
        request(filter, chain);
        assertNotNull(chain.getRequest());
        assertTrue(SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .noneMatch(a -> a.getAuthority().equals("ROLE_SUPERADMIN")));
        assertEquals("B001", chain.getRequest().getParameter("businessCenter"));   // still locked to own center
    }

    @Test
    void blockedSuperAdminIsRefusedAtOnce() throws Exception {
        JwtUtil jwt = mock(JwtUtil.class);
        when(jwt.validateToken("t")).thenReturn(true);
        when(jwt.getUsername("t")).thenReturn("boss");
        when(jwt.getRole("t")).thenReturn("SUPERADMIN");
        LoginUser u = user("boss", "x", "SUPERADMIN");
        u.setBlocked(true);
        when(users.findByLoginName("boss")).thenReturn(Optional.of(u));
        BusinessCenterScope scope = new BusinessCenterScope(mock(EmployeeRepository.class), mock(BusinessCenterRepository.class), users);
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = request(new JwtAuthenticationFilter(jwt, users, scope), chain);
        assertEquals(403, response.getStatus());
        assertNull(chain.getRequest());
    }

    @Test
    void deletedSuperAdminIsRefused() throws Exception {
        JwtUtil jwt = mock(JwtUtil.class);
        when(jwt.validateToken("t")).thenReturn(true);
        when(jwt.getUsername("t")).thenReturn("gone-boss");
        when(jwt.getRole("t")).thenReturn("SUPERADMIN");
        when(users.findByLoginName("gone-boss")).thenReturn(Optional.empty());
        BusinessCenterScope scope = new BusinessCenterScope(mock(EmployeeRepository.class), mock(BusinessCenterRepository.class), users);
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = request(new JwtAuthenticationFilter(jwt, users, scope), chain);
        assertEquals(401, response.getStatus());
        assertNull(chain.getRequest());
    }
}
