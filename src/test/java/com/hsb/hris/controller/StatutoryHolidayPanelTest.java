package com.hsb.hris.controller;

import com.hsb.hris.controller.transaction.StatutoryHolidayController;
import com.hsb.hris.entity.Attendance;
import com.hsb.hris.entity.Employee;
import com.hsb.hris.entity.StatutoryHoliday;
import com.hsb.hris.entity.StatutoryHolidayStatus;
import com.hsb.hris.repository.AttendanceRepository;
import com.hsb.hris.repository.SectionRepository;
import com.hsb.hris.repository.StatutoryHolidayRepository;
import com.hsb.hris.repository.StatutoryHolidayStatusRepository;
import com.hsb.hris.service.master.EmployeeService;
import com.hsb.hris.service.transaction.StatutoryHolidayService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Statutory holiday panel: Working comes from attendance, with the holiday OT and pay of the pay sheet. */
class StatutoryHolidayPanelTest {

    private static Employee employee(String epf) {
        Employee e = new Employee();
        e.setEpfNo(epf);
        e.setFirstName(epf);
        e.setBasicSalary(1500.0);
        e.setStatutoryHolidayEligible(true);
        return e;
    }

    @Test
    @SuppressWarnings("unchecked")
    void workingIsFromAttendanceWithHolidayOtAndPay() {
        StatutoryHoliday holiday = new StatutoryHoliday();
        holiday.setHolidayDate(LocalDate.of(2026, 11, 12));
        holiday.setHolidayName("poya");
        holiday.setWorkingValue(100.0);
        holiday.setNotWorkingValue(100.0);
        StatutoryHolidayRepository holidays = mock(StatutoryHolidayRepository.class);
        when(holidays.findByHolidayDateBetweenOrderByHolidayDateAsc(any(), any())).thenReturn(List.of(holiday));
        // An old manual "Working" for E2, who has no attendance: no longer used
        StatutoryHolidayStatus manual = new StatutoryHolidayStatus();
        manual.setHolidayDate(LocalDate.of(2026, 11, 12));
        manual.setEpfNo("E2");
        manual.setStatus("W");
        StatutoryHolidayStatusRepository statuses = mock(StatutoryHolidayStatusRepository.class);
        when(statuses.findByHolidayDateBetween(any(), any())).thenReturn(List.of(manual));
        StatutoryHolidayService service = new StatutoryHolidayService(holidays, statuses, mock(AttendanceRepository.class), mock(JdbcTemplate.class));

        // E1012 worked 15 h 06 min on the holiday
        Attendance a = new Attendance();
        a.setEpfNo("E1012");
        a.setDayIn(LocalDate.of(2026, 11, 12));
        a.setTotalWorkingHours(15.1);
        a.setTotalOt(6.1);
        AttendanceRepository attendance = mock(AttendanceRepository.class);
        when(attendance.findByAttYearAndAttMonth("2026", "11")).thenReturn(List.of(a));
        EmployeeService employees = mock(EmployeeService.class);
        when(employees.findByBusinessCenter("B001")).thenReturn(List.of(employee("E1012"), employee("E2")));

        Map<String, Object> month = new StatutoryHolidayController(service, employees, attendance, mock(SectionRepository.class))
                .month("2026", "11", "B001");
        List<Map<String, Object>> rows = (List<Map<String, Object>>) month.get("employees");
        Map<String, Object> worked = rows.stream().filter(r -> "E1012".equals(r.get("epfNo"))).findFirst().orElseThrow();
        Map<String, Object> notWorked = rows.stream().filter(r -> "E2".equals(r.get("epfNo"))).findFirst().orElseThrow();
        StatutoryHolidayService.HolidayLine line = ((List<StatutoryHolidayService.HolidayLine>) worked.get("lines")).get(0);

        assertEquals("W", line.status);
        assertEquals(15.1, line.workedHours);
        assertEquals(6.1, line.otHours);            // every minute after 9 hours (6 h 06 min)
        assertEquals(2033.33, line.otAmount);       // 366 min x 1,500 / 9 x 2 / 60
        assertEquals(100.0, worked.get("total"));   // working value
        assertEquals(2133.33, worked.get("payTotal"));
        assertEquals("N", ((List<StatutoryHolidayService.HolidayLine>) notWorked.get("lines")).get(0).status);
        assertEquals(100.0, notWorked.get("payTotal"));   // not working value, no OT
    }
}
