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

/** EPF e-Return: NIC, last name, initials, member number, contributions, earnings, days worked and grade. */
class EpfEReturnTest {

    private final EmployeeRepository employees = mock(EmployeeRepository.class);
    private final ExcelStyleSalaryService salary = mock(ExcelStyleSalaryService.class);
    private final ReportController controller = new ReportController(mock(AttendanceRepository.class),
            mock(DeductionTransactionRepository.class), mock(TDeductionRepository.class), mock(SalaryCalculationRepository.class),
            employees, mock(BusinessCenterRepository.class), mock(DeductionMasterRepository.class), mock(PlantRepository.class), salary);

    private static Employee emp(String epf, String initials, String lastName, String nic, String code) {
        Employee e = new Employee();
        e.setEpfNo(epf);
        e.setFirstName(initials);
        e.setLastName(lastName);
        e.setNicNo(nic);
        e.setEmpCode(code);
        return e;
    }

    private static SalarySheetRow row(String epf, double epfBase, double shift1, double shift2, double poya) {
        SalarySheetRow r = new SalarySheetRow();
        r.epfNo = epf;
        r.employeeName = epf;
        r.nicNo = "";
        r.businessCenter = "B001";
        r.epfBase = epfBase;
        r.shift1Days = shift1;
        r.shift2Days = shift2;
        r.poyaDays = poya;
        return r;
    }

    @Test
    void oneLinePerMemberWithContributionsAndDays() {
        when(employees.findAll()).thenReturn(List.of(
                emp("E1013", "A B C", "BASNAYAKE", "111111111111", "91"),
                emp("E104", "D S D", "PERERA", "785466258V", null)));
        // E1013 worked at two plants this month: earnings and days are added up
        when(salary.buildSalarySheet("2026", "12", null, "B001")).thenReturn(List.of(
                row("E1013", 8000, 8, 0, 0.5), row("E104", 5445, 3, 0, 0), row("E1013", 2000, 2, 0, 0), row("E9", 0, 0, 0, 0)));

        List<Map<String, Object>> lines = controller.epfEReturn("B001", "2026", "12");

        assertEquals(2, lines.size());                                  // E9 has no EPF earnings
        Map<String, Object> perera = lines.get(0);                      // member number order: 104 before 1013
        assertEquals(104L, perera.get("memberNumber"));
        assertEquals("785466258V", perera.get("nicNo"));
        assertEquals("PERERA", perera.get("lastName"));
        assertEquals("D S D", perera.get("initials"));
        assertEquals(5445.00, (Double) perera.get("earnings"), 0.001);
        assertEquals(653.40, (Double) perera.get("employerContribution"), 0.001);   // 12%
        assertEquals(435.60, (Double) perera.get("memberContribution"), 0.001);     // 8%
        assertEquals(1089.00, (Double) perera.get("totalContribution"), 0.001);     // 20%
        assertEquals("91", perera.get("occupationGrade"));             // no code -> 91

        Map<String, Object> basnayake = lines.get(1);
        assertEquals(10000.00, (Double) basnayake.get("earnings"), 0.001);
        assertEquals(10.5, (Double) basnayake.get("daysWorked"), 0.001);
        assertEquals(2000.00, (Double) basnayake.get("totalContribution"), 0.001);
        assertEquals(1200.00, (Double) basnayake.get("employerContribution"), 0.001);
        assertEquals(800.00, (Double) basnayake.get("memberContribution"), 0.001);
    }
}
