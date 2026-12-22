package com.hsb.hris.controller;

import com.hsb.hris.entity.*;
import com.hsb.hris.repository.*;
import com.hsb.hris.service.transaction.StatutoryHolidayService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

/** Employee Work Summary: working dates with day types, day counts, additions and deductions of the month. */
class WorkSummaryTest {

    private final AttendanceRepository attendance = mock(AttendanceRepository.class);
    private final EmployeeRepository employees = mock(EmployeeRepository.class);
    private final TAdditionRepository additions = mock(TAdditionRepository.class);
    private final AdditionMasterRepository additionTypes = mock(AdditionMasterRepository.class);
    private final TDeductionRepository deductions = mock(TDeductionRepository.class);
    private final DeductionMasterRepository deductionTypes = mock(DeductionMasterRepository.class);
    private final DeductionTransactionRepository transactions = mock(DeductionTransactionRepository.class);
    private final StatutoryHolidayService statutory = mock(StatutoryHolidayService.class);
    private final WorkSummaryController controller = new WorkSummaryController(attendance, employees, additions, additionTypes,
            deductions, deductionTypes, transactions, statutory);

    private static Employee emp(String epf, String name, String plant) {
        Employee e = new Employee();
        e.setEpfNo(epf);
        e.setFirstName(name);
        e.setPlantCode(plant);
        e.setBusinessCenter("B001");
        return e;
    }

    private static Attendance day(String epf, String date, String plant, boolean poya, boolean night) {
        Attendance a = new Attendance();
        a.setEpfNo(epf);
        a.setAttYear("2026");
        a.setAttMonth("10");
        a.setDayIn(LocalDate.parse(date));
        a.setPlantCode(plant);
        a.setBusinessCenter("B001");
        a.setSaturdayPoya(poya ? "Y" : "N");
        a.setNightShift(night ? "Y" : "N");
        a.setTimeIn(LocalTime.of(7, 30));
        a.setTimeOut(LocalTime.of(16, 30));
        a.setTotalWorkingHours(9.0);
        a.setTotalOt(1.0);
        return a;
    }

    private void setUp() {
        when(employees.findAll()).thenReturn(List.of(emp("E1", "AMAL", "130013"), emp("E2", "BIMAL", "130013"), emp("E3", "CHAMAL", "130049")));
        when(attendance.findByAttYearAndAttMonth("2026", "10")).thenReturn(List.of(
                day("E1", "2026-10-03", "130013", false, false),
                day("E1", "2026-10-04", "130013", true, false),    // Sunday / Poya
                day("E1", "2026-10-06", "130013", false, true),    // statutory holiday, night shift
                day("E3", "2026-10-03", "130049", false, false)));  // another plant
        StatutoryHoliday h = new StatutoryHoliday();
        h.setHolidayDate(LocalDate.parse("2026-10-06"));
        h.setHolidayName("Vap Poya");
        when(statutory.holidaysForMonth("2026", "10")).thenReturn(List.of(h));

        AdditionMaster dayOff = new AdditionMaster();
        dayOff.setAdditionCode("020");
        dayOff.setAdditionName("Day Off");
        when(additionTypes.findAll()).thenReturn(List.of(dayOff));
        TAddition add = new TAddition();
        add.setEpfNo("E1");
        add.setAddCode("020");
        add.setAddAmount(1500.0);
        add.setAddDays(1.0);
        add.setAddYear("2026");
        add.setAddMonth(BigDecimal.valueOf(10));
        TAddition otherMonth = new TAddition();
        otherMonth.setEpfNo("E1");
        otherMonth.setAddCode("020");
        otherMonth.setAddAmount(9999.0);
        otherMonth.setAddYear("2026");
        otherMonth.setAddMonth(BigDecimal.valueOf(9));
        when(additions.findAll()).thenReturn(List.of(add, otherMonth));

        DeductionMaster phone = new DeductionMaster();
        phone.setDudCode("018");
        phone.setDudName("Telephone");
        when(deductionTypes.findAll()).thenReturn(List.of(phone));
        TDeduction tel = new TDeduction();
        tel.setEpfNo("E1");
        tel.setDidCode("018");
        tel.setDidAmount(300.0);
        tel.setAddYear("2026");
        tel.setAddMonth("10");
        when(deductions.findAll()).thenReturn(List.of(tel));
        DeductionTransaction uniform = new DeductionTransaction();
        uniform.setEpfNo("E1");
        uniform.setDidCode("031");
        uniform.setDeductionName("Uniform");
        uniform.setMonthlyCut(BigDecimal.valueOf(1000));
        uniform.setStartDate(LocalDate.parse("2026-09-01"));
        uniform.setEndDate(LocalDate.parse("2027-01-31"));
        uniform.setStatus("ACTIVE");
        when(transactions.findAll()).thenReturn(List.of(uniform));
    }

    @Test
    void plantWiseShowsEveryEmployeeOfThePlantWithDaysAdditionsAndDeductions() {
        setUp();
        List<Map<String, Object>> blocks = controller.employeeWorkSummary("B001", "2026", "10", "130013", null);

        assertEquals(2, blocks.size());                       // E1 and E2 (no attendance), not E3 of another plant
        Map<String, Object> e1 = blocks.get(0);
        assertEquals("E1", e1.get("epfNo"));
        @SuppressWarnings("unchecked") List<Map<String, Object>> days = (List<Map<String, Object>>) e1.get("days");
        assertEquals(3, days.size());
        assertEquals("2026-10-03", days.get(0).get("date"));
        assertEquals("Normal", days.get(0).get("dayType"));
        assertEquals("Sunday / Poya", days.get(1).get("dayType"));
        assertEquals("Statutory Holiday - Vap Poya", days.get(2).get("dayType"));
        assertEquals(true, days.get(2).get("night"));
        assertEquals(3.0, e1.get("totalDays"));
        assertEquals(1.0, e1.get("normalDays"));
        assertEquals(1.0, e1.get("sundayPoyaDays"));
        assertEquals(1.0, e1.get("statutoryDays"));
        assertEquals(3.0, e1.get("otHours"));

        @SuppressWarnings("unchecked") List<Map<String, Object>> adds = (List<Map<String, Object>>) e1.get("additions");
        assertEquals(1, adds.size());                         // the September addition is not shown
        assertEquals("Day Off", adds.get(0).get("type"));
        assertEquals(1500.0, adds.get(0).get("amount"));
        @SuppressWarnings("unchecked") List<Map<String, Object>> deds = (List<Map<String, Object>>) e1.get("deductions");
        assertEquals(2, deds.size());
        assertTrue(deds.stream().anyMatch(d -> "Telephone".equals(d.get("type")) && (Double) d.get("amount") == 300.0));
        assertTrue(deds.stream().anyMatch(d -> "Uniform (monthly cut)".equals(d.get("type")) && (Double) d.get("amount") == 1000.0));
        assertEquals(1300.0, e1.get("totalDeductions"));

        Map<String, Object> e2 = blocks.get(1);
        assertEquals("E2", e2.get("epfNo"));
        assertEquals(0.0, e2.get("totalDays"));
    }

    @Test
    void employeeWiseShowsOnlyThatEmployee() {
        setUp();
        List<Map<String, Object>> blocks = controller.employeeWorkSummary("B001", "2026", "10", null, "E3");
        assertEquals(1, blocks.size());
        assertEquals("E3", blocks.get(0).get("epfNo"));
        assertEquals(1.0, blocks.get(0).get("totalDays"));
    }
}
