package com.hsb.hris.controller;

import com.hsb.hris.controller.master.AdditionMasterController;
import com.hsb.hris.controller.master.DeductionMasterController;
import com.hsb.hris.controller.master.EmployeeController;
import com.hsb.hris.controller.transaction.StatutoryHolidayController;
import com.hsb.hris.entity.AdditionMaster;
import com.hsb.hris.entity.Employee;
import com.hsb.hris.entity.StatutoryHoliday;
import com.hsb.hris.repository.AdditionMasterRepository;
import com.hsb.hris.repository.AttendanceRepository;
import com.hsb.hris.repository.SectionRepository;
import com.hsb.hris.service.ApprovalService;
import com.hsb.hris.service.ApprovalService.PendingApprovalException;
import com.hsb.hris.service.master.EmployeeService;
import com.hsb.hris.service.master.MasterCodeRenameService;
import com.hsb.hris.service.transaction.StatutoryHolidayService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ApprovalFlowTest {

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), eq(String.class), any(), any())).thenReturn(List.of());
        new ApprovalService(jdbc);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(String user, String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private static StatutoryHoliday holiday() {
        StatutoryHoliday h = new StatutoryHoliday();
        h.setHolidayName("Christmas");
        h.setWorkingValue(1500.0);
        h.setNotWorkingValue(1000.0);
        return h;
    }

    private StatutoryHolidayController holidays(StatutoryHolidayService service) {
        return new StatutoryHolidayController(service, mock(EmployeeService.class), mock(AttendanceRepository.class), mock(SectionRepository.class));
    }

    @Test
    void onlyNonSuperAdminsNeedApproval() {
        assertFalse(ApprovalService.needsApproval());          // no user (internal call)
        signIn("admin1", "ADMIN");
        assertTrue(ApprovalService.needsApproval());
        signIn("super", "SUPERADMIN");
        assertFalse(ApprovalService.needsApproval());
        signIn("super2", "SUPER_ADMIN");
        assertFalse(ApprovalService.needsApproval());
    }

    @Test
    void adminHolidayGoesToApprovalAndIsNotSaved() {
        StatutoryHolidayService service = mock(StatutoryHolidayService.class);
        signIn("admin1", "ADMIN");
        PendingApprovalException ex = assertThrows(PendingApprovalException.class, () -> holidays(service).save("2026-12-25", holiday()));
        assertTrue(ex.getMessage().contains("Statutory holiday 2026-12-25 (Christmas) - add"), ex.getMessage());
        verify(service, never()).saveHoliday(any());
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(startsWith("INSERT INTO dbo.TBL_T_Approval_Request"), (Object[]) args.capture());
        List<Object> values = Arrays.asList(args.getAllValues().get(0));
        assertTrue(values.contains(ApprovalService.STAT_HOLIDAY_SAVE));
        assertTrue(values.contains("admin1"));
        assertTrue(values.contains("Working LKR 1500, Not Working LKR 1000"), values.toString());
    }

    @Test
    void adminHolidayRemoveGoesToApproval() {
        StatutoryHolidayService service = mock(StatutoryHolidayService.class);
        when(service.holidayExists(LocalDate.of(2026, 12, 25))).thenReturn(true);
        signIn("admin1", "ADMIN");
        assertThrows(PendingApprovalException.class, () -> holidays(service).delete("2026-12-25"));
        verify(service, never()).deleteHoliday(any());
    }

    @Test
    void superAdminHolidaySavesDirectly() {
        StatutoryHolidayService service = mock(StatutoryHolidayService.class);
        when(service.saveHoliday(any())).thenAnswer(i -> i.getArgument(0));
        signIn("super", "SUPERADMIN");
        assertEquals(200, holidays(service).save("2026-12-25", holiday()).getStatusCode().value());
        verify(service).saveHoliday(any());
        verify(jdbc, never()).update(startsWith("INSERT INTO dbo.TBL_T_Approval_Request"), (Object[]) any());
    }

    @Test
    void adminSalaryChangeWaitsButOtherFieldsSave() {
        EmployeeService employees = mock(EmployeeService.class);
        Employee saved = new Employee();
        saved.setEpfNo("E72");
        saved.setFirstName("OLD");
        saved.setBasicSalary(1500.0);
        when(employees.findById("E72")).thenReturn(Optional.of(saved));
        when(employees.save(any())).thenAnswer(i -> i.getArgument(0));
        signIn("admin1", "ADMIN");

        Employee edit = new Employee();
        edit.setFirstName("NEW");
        edit.setBasicSalary(1800.0);
        PendingApprovalException ex = assertThrows(PendingApprovalException.class, () -> new EmployeeController(employees).update("E72", edit));
        assertEquals("NEW", saved.getFirstName());            // other changes saved
        assertEquals(1500.0, saved.getBasicSalary());          // salary unchanged until approved
        assertSame(saved, ex.getData());
        verify(employees).save(saved);

        // same salary: no approval needed
        Employee same = new Employee();
        same.setFirstName("NEWER");
        same.setBasicSalary(1500.0);
        assertEquals(200, new EmployeeController(employees).update("E72", same).getStatusCode().value());
    }

    @Test
    void superAdminSalaryChangeSavesDirectly() {
        EmployeeService employees = mock(EmployeeService.class);
        Employee saved = new Employee();
        saved.setEpfNo("E72");
        saved.setBasicSalary(1500.0);
        when(employees.findById("E72")).thenReturn(Optional.of(saved));
        when(employees.save(any())).thenAnswer(i -> i.getArgument(0));
        signIn("super", "SUPERADMIN");
        Employee edit = new Employee();
        edit.setBasicSalary(1800.0);
        new EmployeeController(employees).update("E72", edit);
        assertEquals(1800.0, saved.getBasicSalary());
    }

    @Test
    void adminAdditionTypeGoesToApproval() {
        AdditionMasterRepository repo = mock(AdditionMasterRepository.class);
        AdditionMaster a = new AdditionMaster();
        a.setAdditionCode("TA");
        a.setAdditionName("Transport");
        a.setAdditionValue(500.0);
        signIn("admin1", "ADMIN");
        AdditionMasterController controller = new AdditionMasterController(repo, mock(MasterCodeRenameService.class));
        assertThrows(PendingApprovalException.class, () -> controller.create(a));
        verify(repo, never()).save(any());

        AdditionMaster old = new AdditionMaster();
        old.setAdditionCode("TA");
        old.setAdditionValue(400.0);
        when(repo.findById("TA")).thenReturn(Optional.of(old));
        PendingApprovalException ex = assertThrows(PendingApprovalException.class, () -> controller.update("TA", a));
        assertTrue(ex.getMessage().contains("Addition type TA - change"), ex.getMessage());
        assertThrows(PendingApprovalException.class, () -> controller.delete("TA"));
        verify(repo, never()).deleteById(any());
    }

    @Test
    void changesListsOnlyDifferentFields() {
        AdditionMaster before = new AdditionMaster();
        before.setAdditionCode("TA");
        before.setAdditionValue(400.0);
        before.setAddToEpf("N");
        AdditionMaster after = new AdditionMaster();
        after.setAdditionCode("TA");
        after.setAdditionValue(500.0);
        after.setAddToEpf("Y");
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("additionCode", "Code");
        labels.put("additionValue", "Value");
        labels.put("addToEpf", "Add to EPF");
        assertEquals("Value 400.0 -> 500.0, Add to EPF N -> Y", ApprovalService.changes(before, after, labels));
    }

    @Test
    void onlySuperAdminApprovesAndApprovalAppliesTheChange() throws Exception {
        StatutoryHolidayService service = mock(StatutoryHolidayService.class);
        ApprovalService approvals = mock(ApprovalService.class);
        Map<String, Object> request = new HashMap<>();
        request.put("id", "r1");
        request.put("type", ApprovalService.STAT_HOLIDAY_SAVE);
        request.put("status", "PENDING");
        request.put("payload", "{\"holidayDate\":\"2026-12-25\",\"holidayName\":\"Christmas\",\"workingValue\":1500,\"notWorkingValue\":1000}");
        when(approvals.find("r1")).thenReturn(Optional.of(request));
        ApprovalController controller = new ApprovalController(approvals, service, mock(EmployeeService.class),
                mock(AdditionMasterController.class), mock(DeductionMasterController.class));

        signIn("admin1", "ADMIN");
        assertEquals(403, controller.approve("r1", null).getStatusCode().value());
        verify(service, never()).saveHoliday(any());

        signIn("super", "SUPERADMIN");
        ResponseEntity<?> ok = controller.approve("r1", null);
        assertEquals(200, ok.getStatusCode().value());
        ArgumentCaptor<StatutoryHoliday> saved = ArgumentCaptor.forClass(StatutoryHoliday.class);
        verify(service).saveHoliday(saved.capture());
        assertEquals(LocalDate.of(2026, 12, 25), saved.getValue().getHolidayDate());
        assertEquals(1500.0, saved.getValue().getWorkingValue());
        verify(approvals).decide("r1", "APPROVED", null);
    }

    @Test
    void rejectDoesNotApply() {
        StatutoryHolidayService service = mock(StatutoryHolidayService.class);
        ApprovalService approvals = mock(ApprovalService.class);
        Map<String, Object> request = new HashMap<>(Map.of("id", "r2", "type", ApprovalService.STAT_HOLIDAY_DELETE, "status", "PENDING",
                "payload", "{\"holidayDate\":\"2026-12-25\"}"));
        when(approvals.find("r2")).thenReturn(Optional.of(request));
        ApprovalController controller = new ApprovalController(approvals, service, mock(EmployeeService.class),
                mock(AdditionMasterController.class), mock(DeductionMasterController.class));
        signIn("super", "SUPERADMIN");
        assertEquals(200, controller.reject("r2", Map.of("note", "not a holiday")).getStatusCode().value());
        verify(service, never()).deleteHoliday(any());
        verify(approvals).decide("r2", "REJECTED", "not a holiday");
    }
}
