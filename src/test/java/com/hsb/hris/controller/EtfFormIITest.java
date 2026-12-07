package com.hsb.hris.controller;

import com.hsb.hris.entity.Employee;
import com.hsb.hris.repository.*;
import com.hsb.hris.service.ExcelStyleSalaryService;
import com.hsb.hris.service.ExcelStyleSalaryService.SalarySheetRow;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

/** ETF Form II: member number, initials, surname, NIC and the ETF 3% added up over the period. */
class EtfFormIITest {

    private final EmployeeRepository employees = mock(EmployeeRepository.class);
    private final ExcelStyleSalaryService salary = mock(ExcelStyleSalaryService.class);
    private final ReportController controller = new ReportController(mock(AttendanceRepository.class),
            mock(DeductionTransactionRepository.class), mock(TDeductionRepository.class), mock(SalaryCalculationRepository.class),
            employees, mock(BusinessCenterRepository.class), mock(DeductionMasterRepository.class), mock(PlantRepository.class), salary);

    private static Employee emp(String epf, String initials, String surname, String nic) {
        Employee e = new Employee();
        e.setEpfNo(epf);
        e.setFirstName(initials);
        e.setLastName(surname);
        e.setNicNo(nic);
        return e;
    }

    private static SalarySheetRow row(String epf, double epfBase) {
        SalarySheetRow r = new SalarySheetRow();
        r.epfNo = epf;
        r.employeeName = epf;
        r.nicNo = "";
        r.businessCenter = "B001";
        r.epfBase = epfBase;
        r.etf3 = Math.round(epfBase * 0.03 * 100.0) / 100.0;
        return r;
    }

    @Test
    void oneMonthLikeTheBankSheet() {
        when(employees.findAll()).thenReturn(List.of(
                emp("E2", "L A", "CHANDANA GUNAWARDHANA", "155556000000"),
                emp("E5", "H", "SIRIMANA", "650460910V"),
                emp("91EPF013", "D", "SANDYA JANAKEE", "697780000000")));
        when(salary.buildSalarySheet("2016", "12", null, "B001")).thenReturn(List.of(
                row("E5", 15950), row("E2", 32900), row("91EPF013", 8762), row("E9", 0)));

        List<Map<String, Object>> lines = controller.etfFormII("B001", "2016", "12", "2016", "12");

        assertEquals(3, lines.size());                                   // E9 has no contribution
        assertEquals(2L, lines.get(0).get("memberNumber"));              // in member number order
        assertEquals("L A", lines.get(0).get("initials"));
        assertEquals("CHANDANA GUNAWARDHANA", lines.get(0).get("surname"));
        assertEquals("155556000000", lines.get(0).get("nicNo"));         // NIC kept as text
        assertEquals(987.00, (Double) lines.get(0).get("contribution"), 0.001);
        assertEquals(5L, lines.get(1).get("memberNumber"));
        assertEquals(478.50, (Double) lines.get(1).get("contribution"), 0.001);
        assertEquals(13L, lines.get(2).get("memberNumber"));
        assertEquals(262.86, (Double) lines.get(2).get("contribution"), 0.001);
    }

    @Test
    void sixMonthPeriodAddsUpEachMonth() {
        when(employees.findAll()).thenReturn(List.of(emp("E2", "L A", "CHANDANA", "1")));
        for (int m = 7; m <= 12; m++) {
            when(salary.buildSalarySheet("2016", String.format("%02d", m), null, "B001")).thenReturn(List.of(row("E2", 10000)));
        }
        List<Map<String, Object>> lines = controller.etfFormII("B001", "2016", "7", "2016", "12");
        assertEquals(1800.00, (Double) lines.get(0).get("contribution"), 0.001);   // 6 x 300
        verify(salary, times(6)).buildSalarySheet(anyString(), anyString(), isNull(), eq("B001"));
    }

    @Test
    void memberNumberFromEpfNo() {
        assertEquals(1012L, ReportController.etfMemberNumber("E1012"));
        assertEquals(4L, ReportController.etfMemberNumber("91EPF004"));
        assertEquals(5L, ReportController.etfMemberNumber("EPF005"));
    }
}
