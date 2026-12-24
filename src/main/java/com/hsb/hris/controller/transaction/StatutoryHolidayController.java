package com.hsb.hris.controller.transaction;

import com.hsb.hris.entity.Attendance;
import com.hsb.hris.entity.Employee;
import com.hsb.hris.entity.StatutoryHoliday;
import com.hsb.hris.entity.Section;
import com.hsb.hris.repository.AttendanceRepository;
import com.hsb.hris.repository.SectionRepository;
import com.hsb.hris.service.ApprovalService;
import com.hsb.hris.service.master.EmployeeService;
import com.hsb.hris.service.transaction.StatutoryHolidayService;
import com.hsb.hris.service.transaction.StatutoryHolidayService.EmployeePay;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

@RestController
@RequestMapping("/api/statutory-holidays")
public class StatutoryHolidayController {

    private final StatutoryHolidayService service;
    private final EmployeeService employees;
    private final AttendanceRepository attendanceRepo;
    private final SectionRepository sections;

    public StatutoryHolidayController(StatutoryHolidayService service, EmployeeService employees,
                                      AttendanceRepository attendanceRepo, SectionRepository sections) {
        this.service = service; this.employees = employees; this.attendanceRepo = attendanceRepo; this.sections = sections;
    }

    /** Holidays of the month plus every employee's Working / Not Working status (from attendance), holiday OT and pay. */
    @GetMapping
    public Map<String, Object> month(@RequestParam String year, @RequestParam String month,
                                     @RequestParam(value = "businessCenter", required = false) String businessCenter) {
        String yr = year.trim(), mo = String.format("%02d", Integer.parseInt(month.trim()));
        List<StatutoryHoliday> monthHolidays = service.holidaysForMonth(yr, mo);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("year", yr);
        result.put("month", mo);
        result.put("holidays", monthHolidays);

        List<Map<String, Object>> rows = new ArrayList<>();
        if (!monthHolidays.isEmpty()) {
            String bc = businessCenter == null ? "" : businessCenter.split(" / ", 2)[0].trim();
            List<Employee> empList = bc.isEmpty() || "ALL".equalsIgnoreCase(bc)
                    ? employees.findAll() : employees.findByBusinessCenter(bc);
            Map<String, String> overrides = service.overridesForMonth(yr, mo);
            List<Attendance> monthAttendance = attendanceRepo.findByAttYearAndAttMonth(yr, mo);
            Map<String, List<Attendance>> attendanceByEpf = new HashMap<>();
            for (Attendance a : monthAttendance) {
                if (a.getEpfNo() != null) attendanceByEpf.computeIfAbsent(a.getEpfNo().trim().toUpperCase(), k -> new ArrayList<>()).add(a);
            }
            List<Section> sectionList = sections.findAll();

            for (Employee e : empList) {
                if (e.getEpfNo() == null || e.getEpfNo().isBlank()) continue;
                EmployeePay pay = service.computeForEmployee(e, monthHolidays, overrides, monthAttendance);
                // Holiday OT the same way as the pay sheet: hours after 9 at (Daily Rate / 9) x 2
                List<Attendance> own = attendanceByEpf.getOrDefault(e.getEpfNo().trim().toUpperCase(), List.of());
                double dayRate = dayRate(e, sectionList);
                double otHours = StatutoryHolidayService.holidayOtHours(e, monthHolidays, own);
                double otAmount = StatutoryHolidayService.holidayOtAmount(otHours, dayRate);
                for (StatutoryHolidayService.HolidayLine line : pay.lines) {
                    double worked = 0, lineOt = 0;
                    for (Attendance a : own) {
                        if (!line.date.equals(a.getDayIn())) continue;
                        worked += a.getTotalWorkingHours() == null ? 0 : a.getTotalWorkingHours();
                        lineOt += StatutoryHolidayService.holidayRowOtHours(a);
                    }
                    line.workedHours = worked;
                    line.otHours = pay.eligible ? lineOt : 0;
                    line.otAmount = pay.eligible ? StatutoryHolidayService.holidayOtAmount(lineOt, dayRate) : 0;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("epfNo", pay.epfNo);
                row.put("employeeName", ((e.getFirstName() == null ? "" : e.getFirstName()) + " " +
                        (e.getLastName() == null ? "" : e.getLastName())).trim());
                row.put("plantCode", e.getPlantCode());
                row.put("eligible", pay.eligible);
                row.put("total", pay.total);
                row.put("dayRate", dayRate);
                row.put("otHours", otHours);
                row.put("otAmount", otAmount);
                row.put("payTotal", Math.round((pay.total + otAmount) * 100.0) / 100.0);
                row.put("lines", pay.lines);
                rows.add(row);
            }
            rows.sort(Comparator.comparing(r -> String.valueOf(r.get("epfNo"))));
        }
        result.put("employees", rows);
        return result;
    }

    @PutMapping("/{date}")
    public ResponseEntity<?> save(@PathVariable String date, @RequestBody StatutoryHoliday body) {
        LocalDate d = parseDate(date);
        if (d == null) return ResponseEntity.badRequest().body("Invalid holiday date: " + date);
        body.setHolidayDate(d);
        if (ApprovalService.needsApproval()) {
            boolean exists = service.holidayExists(d);
            String name = body.getHolidayName() == null || body.getHolidayName().isBlank() ? "" : " (" + body.getHolidayName().trim() + ")";
            ApprovalService.get().submitAndStop(ApprovalService.STAT_HOLIDAY_SAVE, d.toString(),
                    "Statutory holiday " + d + name + (exists ? " - change" : " - add"),
                    "Working LKR " + fmt(body.getWorkingValue()) + ", Not Working LKR " + fmt(body.getNotWorkingValue()),
                    body, null, body);
        }
        return ResponseEntity.ok(service.saveHoliday(body));
    }

    @DeleteMapping("/{date}")
    public ResponseEntity<Void> delete(@PathVariable String date) {
        LocalDate d = parseDate(date);
        if (d == null) return ResponseEntity.badRequest().build();
        if (ApprovalService.needsApproval() && service.holidayExists(d)) {
            ApprovalService.get().submitAndStop(ApprovalService.STAT_HOLIDAY_DELETE, d.toString(),
                    "Statutory holiday " + d + " - remove", "Remove the holiday and its Working / Not Working selections",
                    Map.of("holidayDate", d.toString()), null, null);
        }
        return service.deleteHoliday(d) ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }

    /** Body: { "epfNo": "...", "status": "W" | "N" | "AUTO" } - AUTO clears the manual selection. */
    @PutMapping("/{date}/status")
    public ResponseEntity<?> setStatus(@PathVariable String date, @RequestBody Map<String, String> body) {
        LocalDate d = parseDate(date);
        if (d == null) return ResponseEntity.badRequest().body("Invalid holiday date: " + date);
        if (!service.holidayExists(d)) return ResponseEntity.badRequest().body(d + " is not a statutory holiday");
        String epf = body.get("epfNo");
        if (epf == null || epf.isBlank()) return ResponseEntity.badRequest().body("epfNo is required");
        String status = body.get("status") == null ? "" : body.get("status").trim().toUpperCase();
        service.setStatus(d, epf, status);
        return ResponseEntity.ok(Map.of("holidayDate", d.toString(), "epfNo", epf.trim(), "status", status));
    }

    // Day rate as on the pay sheet: the section basic salary when set, otherwise the employee basic salary
    private static double dayRate(Employee e, List<Section> sectionList) {
        double rate = e.getBasicSalary() == null ? 0 : e.getBasicSalary();
        String code = e.getSectionCode() == null ? "" : e.getSectionCode().trim();
        if (code.isEmpty()) return rate;
        for (Section s : sectionList) {
            boolean match = (s.getSectionCode() != null && s.getSectionCode().trim().equalsIgnoreCase(code))
                    || (s.getSectionName() != null && s.getSectionName().trim().equalsIgnoreCase(code));
            if (match) return s.getBasicSalary() != null && s.getBasicSalary() > 0 ? s.getBasicSalary() : rate;
        }
        return rate;
    }

    private static String fmt(Double v) {
        double x = v == null ? 0 : v;
        return x == Math.rint(x) ? String.valueOf((long) x) : String.valueOf(x);
    }

    private LocalDate parseDate(String value) {
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException | NullPointerException ex) {
            return null;
        }
    }
}
