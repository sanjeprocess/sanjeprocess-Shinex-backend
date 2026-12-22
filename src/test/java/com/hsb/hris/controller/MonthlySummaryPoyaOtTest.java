package com.hsb.hris.controller;

import com.hsb.hris.controller.process.MonthlySummaryController;
import com.hsb.hris.entity.Attendance;
import com.hsb.hris.entity.Employee;
import com.hsb.hris.entity.StatutoryHoliday;
import com.hsb.hris.repository.*;
import com.hsb.hris.service.transaction.StatutoryHolidayService;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Payslip values for Sunday Poya and OT, calculated from attendance rows. */
class MonthlySummaryPoyaOtTest {

    private static Attendance row(String day, boolean poya, Double extra, double ot) {
        Attendance a = new Attendance();
        a.setEpfNo("E1");
        a.setDayIn(LocalDate.parse(day));
        a.setSaturdayPoya(poya ? "Y" : "N");
        a.setSundayPoyaExtra(extra);
        a.setTotalOt(ot);
        return a;
    }

    private Map<String, Object> summary(Double employeeExtra, List<Attendance> rows) {
        return summary(2500.0, employeeExtra, rows);
    }

    private Map<String, Object> summary(double basicSalary, Double employeeExtra, List<Attendance> rows) {
        return summary(basicSalary, employeeExtra, rows, List.of(), true);
    }

    // Statutory holiday working / not working value paid for the month
    private double holidayValue = 0;

    // Deduction Transactions screen rows
    private final DeductionTransactionRepository transactions = mock(DeductionTransactionRepository.class);

    // Transaction Additions of the month and their Addition Types
    private final List<com.hsb.hris.entity.TAddition> additionRows = new ArrayList<>();
    private final List<com.hsb.hris.entity.AdditionMaster> additionTypes = new ArrayList<>();

    private void addAddition(String code, String name, boolean addToEpf, double amount) {
        com.hsb.hris.entity.AdditionMaster type = new com.hsb.hris.entity.AdditionMaster();
        type.setAdditionCode(code);
        type.setAdditionName(name);
        type.setAddToEpf(addToEpf ? "Y" : "N");
        additionTypes.add(type);
        com.hsb.hris.entity.TAddition add = new com.hsb.hris.entity.TAddition();
        add.setEpfNo("E1");
        add.setAddCode(code);
        add.setAddAmount(amount);
        add.setAddYear("2026");
        add.setAddMonth(java.math.BigDecimal.valueOf(10));
        additionRows.add(add);
    }

    @Test
    void addToEpfTickChargesEpfAndEtfOnThePaySheetToo() {
        List<Attendance> rows = new ArrayList<>();
        for (int d = 1; d <= 4; d++) rows.add(row(String.format("2026-10-%02d", d + 4), false, null, 0));   // 4 x 2,500 = 10,000
        addAddition("E1", "Special Allowance", true, 1000);   // ticked: EPF / ETF charged on it
        addAddition("E2", "Festival Bonus", false, 5000);     // not ticked: no EPF / ETF on it

        Map<String, Object> result = summary(null, rows);

        assertEquals(10000.0 * 0.08 + 1000 * 0.08, (Double) result.get("epf8"), 0.001);    // 880.00
        assertEquals(11000.0 * 0.12, (Double) result.get("epf12"), 0.001);                 // 1,320.00
        assertEquals(11000.0 * 0.03, (Double) result.get("etf3"), 0.001);                  // 330.00
        assertEquals(16000.0, (Double) result.get("grossSalary"), 0.001);                  // both additions are paid
    }

    private static com.hsb.hris.entity.DeductionTransaction cut(String name, Boolean uniform, double monthly, String start, String end, String status) {
        com.hsb.hris.entity.DeductionTransaction dt = new com.hsb.hris.entity.DeductionTransaction();
        dt.setEpfNo("E1");
        dt.setDidCode("U1");
        dt.setDeductionName(name);
        dt.setUniform(uniform);
        dt.setMonthlyCut(java.math.BigDecimal.valueOf(monthly));
        dt.setStartDate(LocalDate.parse(start));
        dt.setEndDate(LocalDate.parse(end));
        dt.setStatus(status);
        return dt;
    }

    private Map<String, Object> summary(double basicSalary, Double employeeExtra, List<Attendance> rows,
                                        List<StatutoryHoliday> holidays, boolean eligible) {
        Employee employee = new Employee();
        employee.setEpfNo("E1");
        employee.setFirstName("Test");
        employee.setBasicSalary(basicSalary);
        employee.setSundayPoyaExtra(employeeExtra);
        employee.setStatutoryHolidayEligible(eligible);

        EmployeeRepository employees = mock(EmployeeRepository.class);
        when(employees.findByTrimmedEpfNo("E1")).thenReturn(Optional.of(employee));
        AttendanceRepository attendance = mock(AttendanceRepository.class);
        when(attendance.findByEpfNoAndAttYearAndAttMonth("E1", "2026", "10")).thenReturn(rows);
        StatutoryHolidayService statutory = mock(StatutoryHolidayService.class);
        StatutoryHolidayService.EmployeePay pay = new StatutoryHolidayService.EmployeePay();
        pay.total = holidayValue;
        when(statutory.computeForEmployee(any(Employee.class), anyString(), anyString(), any())).thenReturn(pay);
        when(statutory.holidaysForMonth("2026", "10")).thenReturn(holidays);

        TAdditionRepository additionRepo = mock(TAdditionRepository.class);
        when(additionRepo.findAll()).thenReturn(additionRows);
        AdditionMasterRepository additionMasterRepo = mock(AdditionMasterRepository.class);
        when(additionMasterRepo.findAll()).thenReturn(additionTypes);
        return new MonthlySummaryController(employees, additionRepo, mock(TDeductionRepository.class),
                mock(TLoanRepository.class), mock(AttendanceSummaryRepository.class), additionMasterRepo,
                mock(DeductionMasterRepository.class), attendance, mock(PlantRepository.class), mock(SectionRepository.class),
                statutory, transactions).summary("E1", "2026", "10");
    }

    @Test
    void twoSundayPoyaDaysPayEachRowsExtraOnce() {
        List<Attendance> rows = new ArrayList<>(List.of(
                row("2026-10-04", true, 3750.0, 0),
                row("2026-10-11", true, 3750.0, 0),
                row("2026-10-12", false, null, 0)));

        Map<String, Object> result = summary(null, rows);

        assertEquals(2.0, result.get("poyaDays"));
        assertEquals(7500.0, result.get("poyaAmount"));   // not 2 x 7,500 = 15,000
        assertEquals(3750.0, result.get("poyaRate"));
        assertEquals(1.0, result.get("normalDays"));
    }

    @Test
    void differentExtrasAreAddedExactly() {
        Map<String, Object> result = summary(null, new ArrayList<>(List.of(
                row("2026-10-04", true, 1000.0, 0),
                row("2026-10-11", true, 2500.0, 0),
                row("2026-10-12", false, null, 0))));

        assertEquals(3500.0, result.get("poyaAmount"));
    }

    @Test
    void rowWithoutExtraUsesEmployeeValueThenOneAndHalfRate() {
        List<Attendance> rows = List.of(row("2026-10-04", true, null, 0), row("2026-10-12", false, null, 0));

        assertEquals(1000.0, summary(1000.0, new ArrayList<>(rows)).get("poyaAmount"));
        assertEquals(3750.0, summary(null, new ArrayList<>(rows)).get("poyaAmount"));   // 2,500 x 1.5
    }

    @Test
    void extraOnANonPoyaRowIsNotPaid() {
        Map<String, Object> result = summary(null, new ArrayList<>(List.of(row("2026-10-12", false, 500.0, 0))));

        assertEquals(0.0, result.get("poyaAmount"));
    }

    @Test
    void monthOfOnlySundayPoyaIsNotAlsoPaidAsNormalDays() {
        Map<String, Object> result = summary(null, new ArrayList<>(List.of(
                row("2026-10-04", true, 3750.0, 0),
                row("2026-10-11", true, 3750.0, 0))));

        assertEquals(0.0, result.get("normalDays"));
        assertEquals(0.0, result.get("normalAmount"));
        assertEquals(7500.0, result.get("poyaAmount"));
        assertEquals(7500.0, result.get("grossSalary"));
    }

    @Test
    void epfIsChargedOnNormalAndSundayPoyaPay() {
        Map<String, Object> result = summary(null, new ArrayList<>(List.of(
                row("2026-10-04", true, 3750.0, 0),
                row("2026-10-12", false, null, 0))));

        assertEquals(6250.0 * 0.08, (Double) result.get("epf8"), 0.001);  // (2,500 + 3,750) x 8%
    }

    @Test
    void specialDaysArePaidAsNormalDays() {
        Attendance special = row("2026-10-13", false, null, 0);
        special.setSpecialDay("Y");
        Map<String, Object> result = summary(null, new ArrayList<>(List.of(row("2026-10-12", false, null, 0), special)));

        assertEquals(2.0, result.get("normalDays"));
        assertEquals(5000.0, result.get("normalAmount"));
    }

    @Test
    void savedAttendanceFillsEveryPaySheetField() {
        List<Attendance> rows = new ArrayList<>();
        for (int day = 1; day <= 20; day++) rows.add(row(String.format("2026-10-%02d", day), false, null, day <= 4 ? 1.0 : 0));

        Map<String, Object> result = summary(500.0, null, rows);

        assertEquals(20.0, result.get("normalDays"));
        assertEquals(500.0, result.get("normalRate"));
        assertEquals(10000.0, result.get("normalAmount"));
        assertEquals(4.0, result.get("overtimeHours"));
        assertEquals(93.75, result.get("overtimeRate"));
        assertEquals(375.0, result.get("overtimeAmount"));
        assertEquals(10375.0, result.get("grossSalary"));
        assertEquals(800.0, (Double) result.get("epf8"), 0.001);
        assertEquals(800.0, (Double) result.get("totalDeductions"), 0.001);
        assertEquals(9575.0, (Double) result.get("netSalary"), 0.001);
        assertEquals(1200.0, (Double) result.get("epf12"), 0.001);
        assertEquals(300.0, (Double) result.get("etf3"), 0.001);
    }

    @Test
    void monthWithNoSavedAttendanceIsZeroWithTheRatesStillShown() {
        Map<String, Object> result = summary(500.0, null, new ArrayList<>());

        assertEquals(0.0, result.get("normalDays"));
        assertEquals(500.0, result.get("normalRate"));
        assertEquals(93.75, result.get("overtimeRate"));
        assertEquals(0.0, result.get("grossSalary"));
        assertEquals(0.0, result.get("netSalary"));
    }

    @Test
    void otAmountIsSavedOtHoursTimesOneAndHalfHourlyRate() {
        Map<String, Object> result = summary(null, new ArrayList<>(List.of(
                row("2026-10-12", false, null, 1.0),
                row("2026-10-13", false, null, 0.5))));

        assertEquals(1.5, result.get("overtimeHours"));
        assertEquals(468.75, result.get("overtimeRate")); // 2,500 / 8 x 1.5
        assertEquals(703.13, result.get("overtimeAmount"));
    }
    private static StatutoryHoliday holiday(String day) {
        StatutoryHoliday h = new StatutoryHoliday();
        h.setHolidayDate(LocalDate.parse(day));
        return h;
    }

    @Test
    void otOnAStatutoryHolidayIsPaidOnTheStatutoryLine() {
        // Day Rate 1,800: 1,800 / 9 = 200 an hour, x 2 = 400; 5 OT hours = 2,000
        Map<String, Object> result = summary(1800.0, null, new ArrayList<>(List.of(
                row("2026-10-12", false, null, 2.0),
                row("2026-10-21", false, null, 5.0))), List.of(holiday("2026-10-21")), true);

        assertEquals(5.0, result.get("statutoryOtHours"));
        assertEquals(400.0, result.get("statutoryOtRate"));
        assertEquals(2000.0, result.get("statutoryOtAmount"));
        assertEquals(2000.0, result.get("statutoryHolidayAmount"));
        assertEquals(2.0, result.get("overtimeHours"));      // only the normal day's OT
        assertEquals(675.0, result.get("overtimeAmount"));   // 2 x 1,800 / 8 x 1.5
        assertEquals(1.0, result.get("normalDays"));         // the holiday is not also a normal day
        assertEquals(1800.0 + 675.0 + 2000.0, result.get("grossSalary"));
        assertEquals(1800.0 * 0.08, (Double) result.get("epf8"), 0.001);  // OT is not in the EPF amount
    }

    @Test
    void holidayOtStaysNormalOtWhenNotEligibleOrNoHoliday() {
        List<Attendance> rows = List.of(row("2026-10-12", false, null, 2.0), row("2026-10-21", false, null, 5.0));

        Map<String, Object> notEligible = summary(1800.0, null, new ArrayList<>(rows), List.of(holiday("2026-10-21")), false);
        Map<String, Object> noHoliday = summary(1800.0, null, new ArrayList<>(rows), List.of(), true);

        for (Map<String, Object> result : List.of(notEligible, noHoliday)) {
            assertEquals(0.0, result.get("statutoryOtAmount"));
            assertEquals(7.0, result.get("overtimeHours"));
            assertEquals(2362.5, result.get("overtimeAmount"));   // 7 x 337.50
        }
    }

    @Test
    void nightShiftDaysAreCountedForTheNightLineAndTotalsStayTheSame() {
        Attendance night = row("2026-10-13", false, null, 0);
        night.setNightShift("Y");
        Attendance poyaNight = row("2026-10-04", true, 2250.0, 0);
        poyaNight.setNightShift("Y");
        Map<String, Object> result = summary(1500.0, null, new ArrayList<>(List.of(row("2026-10-12", false, null, 0), night, poyaNight)));

        assertEquals(2.0, result.get("normalDays"));
        assertEquals(1.0, result.get("nightNormalDays"));   // the Poya night stays on the Poya line
        assertEquals(2.0, result.get("nightDays"));
        assertEquals(3000.0, result.get("normalAmount"));
        assertEquals(5250.0, result.get("grossSalary"));   // 2 x 1,500 + 2,250, unchanged
    }

    @Test
    void dayOffDaysAreCountedForTheDayOffLineAndTotalsStayTheSame() {
        Attendance off = row("2026-10-14", false, null, 0);
        off.setDayOff("Y");
        Attendance offNight = row("2026-10-15", false, null, 0);
        offNight.setDayOff("Y");
        offNight.setNightShift("Y");
        Attendance poyaOff = row("2026-10-04", true, 2250.0, 0);
        poyaOff.setDayOff("Y");
        Map<String, Object> result = summary(1500.0, null, new ArrayList<>(List.of(row("2026-10-12", false, null, 0), off, offNight, poyaOff)));

        assertEquals(3.0, result.get("normalDays"));
        assertEquals(2.0, result.get("dayOffDays"));        // the Poya day stays on the Poya line
        assertEquals(0.0, result.get("nightNormalDays"));   // a day off is not also shown as a night
        assertEquals(4500.0, result.get("normalAmount"));
        assertEquals(4500.0 + 2250.0, result.get("grossSalary"));   // unchanged: still paid at the day rate
    }

    private static Attendance worked(String day, double hours, double ot) {
        Attendance a = row(day, false, null, ot);
        a.setTotalWorkingHours(hours);
        return a;
    }

    @Test
    @SuppressWarnings("unchecked")
    void statutoryHolidayDayValueCoversNineHoursAndTheRestIsDoubleOt() {
        // Day Rate 1,500, 15 hours on the holiday: 9 hours in the day value, 6 hours OT at 1,500 / 9 x 2
        holidayValue = 100;
        Map<String, Object> result = summary(1500.0, null, new ArrayList<>(List.of(worked("2026-10-21", 15, 6))),
                List.of(holiday("2026-10-21")), true);

        assertEquals(0.0, result.get("normalDays"));               // the worked holiday is not a normal day
        assertEquals(0.0, result.get("normalAmount"));
        assertEquals(1.0, result.get("statutoryWorkedDays"));
        assertEquals(1.0, ((Map<String, Object>) result.get("attendance")).get("workingDays"));              // still a day worked
        assertEquals(6.0, result.get("statutoryOtHours"));
        assertEquals(333.33, result.get("statutoryOtRate"));
        assertEquals(2000.0, result.get("statutoryOtAmount"));     // exactly, not 6 x 333.33 = 1,999.98
        assertEquals(2100.0, result.get("statutoryHolidayAmount")); // working value 100 + OT 2,000
        assertEquals(0.0, result.get("overtimeHours"));            // not also paid as 1.5 OT
        assertEquals(6.0, result.get("totalOtHours"));
        assertEquals(2100.0, result.get("grossSalary"));           // statutory holiday line only
    }

    @Test
    void holidayOtFollowsTheNineHoursNotTheSavedOt() {
        // The row was saved with 6.5 OT (counted after 8.5 hours); on a holiday only hours after 9 are OT
        Map<String, Object> result = summary(1500.0, null, new ArrayList<>(List.of(
                worked("2026-10-20", 11, 2),
                worked("2026-10-21", 15, 6.5))), List.of(holiday("2026-10-21")), true);

        assertEquals(6.0, result.get("statutoryOtHours"));
        assertEquals(2000.0, result.get("statutoryOtAmount"));
        assertEquals(2.0, result.get("overtimeHours"));            // only the normal day OT, still 1.5x
        assertEquals(562.5, result.get("overtimeAmount"));         // 2 x 1,500 / 8 x 1.5
        assertEquals(8.0, result.get("totalOtHours"));
    }

    @Test
    void holidayWithinNineHoursHasNoHolidayOt() {
        Map<String, Object> result = summary(1500.0, null, new ArrayList<>(List.of(worked("2026-10-21", 9, 0.5))),
                List.of(holiday("2026-10-21")), true);

        assertEquals(0.0, result.get("statutoryOtHours"));
        assertEquals(0.0, result.get("statutoryOtAmount"));
        assertEquals(0.0, result.get("overtimeHours"));
    }

    @Test
    void holidayOtIsCountedByTheMinute() {
        // 15.1 hours = 6 h 06 min after the first 9 = 6.1 h; 366 x 1,500 / 9 x 2 / 60 = 2,033.33
        holidayValue = 100;
        Map<String, Object> result = summary(1500.0, null, new ArrayList<>(List.of(worked("2026-10-21", 15.1, 6.1))),
                List.of(holiday("2026-10-21")), true);
        assertEquals(6.1, result.get("statutoryOtHours"));
        assertEquals(2033.33, result.get("statutoryOtAmount"));
        assertEquals(2133.33, result.get("statutoryHolidayAmount"));

        // 07:30 - 18:32 on the holiday: 11.03 h worked, 2 h 02 min OT = 677.78
        Map<String, Object> example = summary(1500.0, null, new ArrayList<>(List.of(worked("2026-10-21", 11.03, 2.03))),
                List.of(holiday("2026-10-21")), true);
        assertEquals(2.03, example.get("statutoryOtHours"));
        assertEquals(677.78, example.get("statutoryOtAmount"));
    }

    @Test
    void normalOtIsPaidByTheMinute() {
        // 07:30 - 18:32 on a normal day: 2 h 02 min OT at 1,500 / 8 x 1.5 = 122 x 281.25 / 60 = 571.88
        Map<String, Object> result = summary(1500.0, null, new ArrayList<>(List.of(worked("2026-10-20", 11.03, 2.03))));
        assertEquals(2.03, result.get("overtimeHours"));
        assertEquals(571.88, result.get("overtimeAmount"));

        // 2 h 10 min and 5 min
        assertEquals(609.38, summary(1500.0, null, new ArrayList<>(List.of(worked("2026-10-20", 11.17, 2.17)))).get("overtimeAmount"));
        assertEquals(23.44, summary(1500.0, null, new ArrayList<>(List.of(worked("2026-10-20", 9.08, 0.08)))).get("overtimeAmount"));
    }

    @Test
    void notTickedEmployeeWorkingOnAHolidayIsANormalDayWithNormalOt() {
        holidayValue = 0;
        Map<String, Object> result = summary(1500.0, null, new ArrayList<>(List.of(worked("2026-10-21", 15, 6))),
                List.of(holiday("2026-10-21")), false);

        assertEquals(1.0, result.get("normalDays"));
        assertEquals(1500.0, result.get("normalAmount"));
        assertEquals(0.0, result.get("statutoryHolidayAmount"));
        assertEquals(6.0, result.get("overtimeHours"));            // normal 1.5x OT
        assertEquals(1687.5, result.get("overtimeAmount"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void workedHolidayAndNormalDaysTogether() {
        // 2 normal days + the holiday (15 h): normal pay 2 x 1,500, holiday 1,000 working value + 6 h OT
        holidayValue = 1000;
        Map<String, Object> result = summary(1500.0, null, new ArrayList<>(List.of(
                worked("2026-10-20", 9, 0), worked("2026-10-22", 9, 0), worked("2026-10-21", 15, 6))),
                List.of(holiday("2026-10-21")), true);

        assertEquals(2.0, result.get("normalDays"));
        assertEquals(3000.0, result.get("normalAmount"));
        assertEquals(3.0, ((Map<String, Object>) result.get("attendance")).get("workingDays"));
        assertEquals(3000.0, result.get("statutoryHolidayAmount"));  // 1,000 + 2,000
        assertEquals(6000.0, result.get("grossSalary"));
    }

    @Test
    void epfIsChargedOnTheStatutoryHolidayValueButNotItsOt() {
        // Worked only the holiday: value 1,000 + 2 h OT at 500 / 9 x 2 (222.22); EPF on the 1,000 only
        holidayValue = 1000;
        Map<String, Object> result = summary(500.0, null, new ArrayList<>(List.of(worked("2026-10-21", 11, 2))),
                List.of(holiday("2026-10-21")), true);

        assertEquals(1222.22, result.get("grossSalary"));
        assertEquals(80.0, (Double) result.get("epf8"), 0.001);    // 1,000 x 8%
        assertEquals(120.0, (Double) result.get("epf12"), 0.001);  // 1,000 x 12%
        assertEquals(30.0, (Double) result.get("etf3"), 0.001);    // 1,000 x 3%
        assertEquals(1142.22, (Double) result.get("netSalary"), 0.001);
    }

    @Test
    void uniformCutOfTheMonthIsAPaySheetDeduction() {
        // 5,000 at 1,000 a month Oct 2026 - Feb 2027; another uniform that ended; an advance (not uniform)
        when(transactions.findAll()).thenReturn(List.of(
                cut("Uniform", true, 1000, "2026-10-01", "2027-02-28", "ACTIVE"),
                cut("Uniform", true, 500, "2026-06-01", "2026-09-30", "ACTIVE"),
                cut("Salary Advance", false, 2000, "2026-10-01", "2026-12-31", "ACTIVE")));
        Map<String, Object> result = summary(500.0, null, new ArrayList<>(List.of(row("2026-10-12", false, null, 0))));

        assertEquals(1000.0, result.get("uniformDeduction"));
        assertEquals(40.0 + 1000.0, (Double) result.get("totalDeductions"), 0.001);   // EPF 8% of 500 + uniform
        assertEquals(500.0 - 1040.0, (Double) result.get("netSalary"), 0.001);
    }

    @Test
    void noUniformTransactionChangesNothing() {
        Map<String, Object> result = summary(500.0, null, new ArrayList<>(List.of(row("2026-10-12", false, null, 0))));

        assertEquals(0.0, result.get("uniformDeduction"));
        assertEquals(40.0, (Double) result.get("totalDeductions"), 0.001);
    }
}
