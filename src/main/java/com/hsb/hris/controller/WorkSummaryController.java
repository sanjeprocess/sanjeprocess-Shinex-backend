package com.hsb.hris.controller;

import com.hsb.hris.entity.*;
import com.hsb.hris.repository.*;
import com.hsb.hris.security.BusinessCenterScope;
import com.hsb.hris.service.transaction.StatutoryHolidayService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.*;

/**
 * Employee Work Summary: for a month, plant wise (every employee of the plant) or for one employee -
 * each working date with its day type (Normal, Sunday / Poya, Statutory Holiday, Day Off, Night, Half day),
 * the day counts, and the month's additions and deductions with their type and amount.
 * Read only; nothing is calculated differently from the pay sheet - it only lists what is saved.
 */
@RestController
@RequestMapping("/api/reports")
public class WorkSummaryController {

    private final AttendanceRepository attendance;
    private final EmployeeRepository employees;
    private final TAdditionRepository additions;
    private final AdditionMasterRepository additionTypes;
    private final TDeductionRepository deductions;
    private final DeductionMasterRepository deductionTypes;
    private final DeductionTransactionRepository deductionTransactions;
    private final StatutoryHolidayService statutoryHolidays;

    public WorkSummaryController(AttendanceRepository attendance, EmployeeRepository employees,
                                 TAdditionRepository additions, AdditionMasterRepository additionTypes,
                                 TDeductionRepository deductions, DeductionMasterRepository deductionTypes,
                                 DeductionTransactionRepository deductionTransactions, StatutoryHolidayService statutoryHolidays) {
        this.attendance = attendance;
        this.employees = employees;
        this.additions = additions;
        this.additionTypes = additionTypes;
        this.deductions = deductions;
        this.deductionTypes = deductionTypes;
        this.deductionTransactions = deductionTransactions;
        this.statutoryHolidays = statutoryHolidays;
    }

    @GetMapping("/employee-work-summary")
    public List<Map<String, Object>> employeeWorkSummary(
            @RequestParam String businessCenter,
            @RequestParam String year,
            @RequestParam String month,
            @RequestParam(required = false) String plant,
            @RequestParam(required = false) String epfNo) {
        String yr = year.trim();
        String mo = String.format("%02d", Integer.parseInt(month.trim()));
        String center = businessCenter == null ? "ALL" : businessCenter.trim();
        boolean allCenters = center.isEmpty() || "ALL".equalsIgnoreCase(center);
        String onlyEpf = epfNo == null || epfNo.isBlank() ? null : epfNo.trim().toUpperCase();
        String onlyPlant = plant == null || plant.isBlank() ? null : plantCodeOf(plant);
        if (onlyEpf != null) BusinessCenterScope.assertEmployee(onlyEpf);

        // Employees by EPF No
        Map<String, Employee> employeeByEpf = new HashMap<>();
        for (Employee e : employees.findAll()) {
            if (e.getEpfNo() != null) employeeByEpf.putIfAbsent(e.getEpfNo().trim().toUpperCase(), e);
        }

        // The month's attendance rows that belong to the selection
        Map<String, List<Attendance>> daysByEpf = new TreeMap<>();
        for (Attendance a : attendance.findByAttYearAndAttMonth(yr, mo)) {
            if (a.getEpfNo() == null || !yr.equals(trim(a.getAttYear())) || !mo.equals(trim(a.getAttMonth()))) continue;
            String epf = a.getEpfNo().trim().toUpperCase();
            if (!BusinessCenterScope.allows(a.getBusinessCenter())) continue;
            if (onlyEpf != null) {
                if (!onlyEpf.equals(epf)) continue;
            } else {
                if (!allCenters && !BusinessCenterScope.sameCenter(a.getBusinessCenter(), center)) continue;
                if (onlyPlant != null && !onlyPlant.equals(plantCodeOf(rowPlant(a)))) continue;
            }
            daysByEpf.computeIfAbsent(epf, k -> new ArrayList<>()).add(a);
        }
        // Plant wise: every employee of the plant, also those with no attendance this month
        Set<String> selected = new TreeSet<>(daysByEpf.keySet());
        if (onlyEpf != null) selected.add(onlyEpf);
        else if (onlyPlant != null) {
            for (Map.Entry<String, Employee> e : employeeByEpf.entrySet()) {
                Employee emp = e.getValue();
                if (!onlyPlant.equals(plantCodeOf(emp.getPlantCode()))) continue;
                if (!allCenters && !BusinessCenterScope.sameCenter(emp.getBusinessCenter(), center)) continue;
                if (!BusinessCenterScope.allows(emp.getBusinessCenter())) continue;
                selected.add(e.getKey());
            }
        }

        // Statutory holidays of the month
        Map<LocalDate, String> holidays = new HashMap<>();
        for (StatutoryHoliday h : statutoryHolidays.holidaysForMonth(yr, mo)) {
            if (h.getHolidayDate() != null) holidays.put(h.getHolidayDate(), h.getHolidayName() == null ? "" : h.getHolidayName().trim());
        }

        // Type names
        Map<String, String> additionNames = new HashMap<>();
        for (AdditionMaster m : additionTypes.findAll()) {
            if (m.getAdditionCode() != null) additionNames.put(m.getAdditionCode().trim().toUpperCase(), trim(m.getAdditionName()));
        }
        Map<String, String> deductionNames = new HashMap<>();
        for (DeductionMaster m : deductionTypes.findAll()) {
            if (m.getDudCode() != null) deductionNames.put(m.getDudCode().trim().toUpperCase(), trim(m.getDudName()));
        }

        // The month's additions and deductions of the selected employees
        Map<String, List<Map<String, Object>>> additionsByEpf = new HashMap<>();
        for (TAddition a : additions.findAll()) {
            if (a.getEpfNo() == null || a.getAddMonth() == null || !yr.equals(trim(a.getAddYear()))) continue;
            if (!mo.equals(String.format("%02d", a.getAddMonth().intValue()))) continue;
            String epf = a.getEpfNo().trim().toUpperCase();
            if (!selected.contains(epf)) continue;
            String code = trim(a.getAddCode());
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("code", code);
            line.put("type", additionNames.getOrDefault(code.toUpperCase(), code));
            line.put("days", a.getAddDays());
            line.put("amount", round2(a.getAddAmount() == null ? 0 : a.getAddAmount()));
            additionsByEpf.computeIfAbsent(epf, k -> new ArrayList<>()).add(line);
        }
        Map<String, List<Map<String, Object>>> deductionsByEpf = new HashMap<>();
        for (TDeduction d : deductions.findAll()) {
            if (d.getEpfNo() == null) continue;
            String epf = d.getEpfNo().trim().toUpperCase();
            if (!selected.contains(epf)) continue;
            boolean thisMonth = yr.equals(trim(d.getAddYear())) && mo.equals(twoDigits(d.getAddMonth()));
            boolean everyMonth = "Y".equalsIgnoreCase(trim(d.getEveryMonth()));
            if (!thisMonth && !everyMonth) continue;
            String code = trim(d.getDidCode());
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("code", code);
            line.put("type", deductionNames.getOrDefault(code.toUpperCase(), code) + (everyMonth && !thisMonth ? " (every month)" : ""));
            line.put("amount", round2(d.getDidAmount() == null ? 0 : d.getDidAmount()));
            deductionsByEpf.computeIfAbsent(epf, k -> new ArrayList<>()).add(line);
        }
        LocalDate monthStart = LocalDate.of(Integer.parseInt(yr), Integer.parseInt(mo), 1);
        LocalDate monthEnd = monthStart.withDayOfMonth(monthStart.lengthOfMonth());
        for (DeductionTransaction t : deductionTransactions.findAll()) {
            if (t.getEpfNo() == null || t.getMonthlyCut() == null || !"ACTIVE".equalsIgnoreCase(trim(t.getStatus()))) continue;
            if ((t.getStartDate() != null && t.getStartDate().isAfter(monthEnd)) || (t.getEndDate() != null && t.getEndDate().isBefore(monthStart))) continue;
            String epf = t.getEpfNo().trim().toUpperCase();
            if (!selected.contains(epf)) continue;
            String code = trim(t.getDidCode());
            String name = trim(t.getDeductionName()).isEmpty() ? deductionNames.getOrDefault(code.toUpperCase(), code) : trim(t.getDeductionName());
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("code", code);
            line.put("type", name + " (monthly cut)");
            line.put("amount", round2(t.getMonthlyCut().doubleValue()));
            deductionsByEpf.computeIfAbsent(epf, k -> new ArrayList<>()).add(line);
        }

        // One block per employee
        List<Map<String, Object>> result = new ArrayList<>();
        for (String epf : selected) {
            Employee emp = employeeByEpf.get(epf);
            List<Attendance> rows = new ArrayList<>(daysByEpf.getOrDefault(epf, List.of()));
            rows.sort(Comparator.comparing((Attendance a) -> a.getDayIn() == null ? LocalDate.MIN : a.getDayIn()));
            List<Map<String, Object>> days = new ArrayList<>();
            double total = 0, normal = 0, sundayPoya = 0, statutory = 0, night = 0, dayOff = 0, ot = 0, hours = 0;
            for (Attendance a : rows) {
                boolean half = a.getHalfDay() != null && (a.getHalfDay() == 1.0 || a.getHalfDay() == 0.5);
                double weight = half ? 0.5 : 1.0;
                boolean isNight = "Y".equalsIgnoreCase(a.getNightShift()) || "Y".equalsIgnoreCase(a.getFullNight());
                boolean isDayOff = "Y".equalsIgnoreCase(a.getDayOff());
                String holiday = a.getDayIn() == null ? null : holidays.get(a.getDayIn());
                String dayType;
                if (holiday != null) { dayType = "Statutory Holiday" + (holiday.isEmpty() ? "" : " - " + holiday); statutory += weight; }
                else if ("Y".equalsIgnoreCase(a.getSaturdayPoya())) { dayType = "Sunday / Poya"; sundayPoya += weight; }
                else if ("Y".equalsIgnoreCase(a.getSpecialDay())) { dayType = "Special"; normal += weight; }
                else { dayType = "Normal"; normal += weight; }
                if (isNight) night += weight;
                if (isDayOff) dayOff += weight;
                total += weight;
                ot += a.getTotalOt() == null ? 0 : a.getTotalOt();
                hours += a.getTotalWorkingHours() == null ? 0 : a.getTotalWorkingHours();
                Map<String, Object> day = new LinkedHashMap<>();
                day.put("date", a.getDayIn() == null ? null : a.getDayIn().toString());
                day.put("plant", plantCodeOf(rowPlant(a)));
                day.put("dayType", dayType);
                day.put("night", isNight);
                day.put("dayOff", isDayOff);
                day.put("halfDay", half);
                day.put("timeIn", a.getTimeIn() == null ? "" : a.getTimeIn().toString());
                day.put("timeOut", a.getTimeOut() == null ? "" : a.getTimeOut().toString());
                day.put("hours", round2(a.getTotalWorkingHours() == null ? 0 : a.getTotalWorkingHours()));
                day.put("otHours", round2(a.getTotalOt() == null ? 0 : a.getTotalOt()));
                days.add(day);
            }
            List<Map<String, Object>> adds = additionsByEpf.getOrDefault(epf, List.of());
            List<Map<String, Object>> deds = deductionsByEpf.getOrDefault(epf, List.of());
            Map<String, Object> block = new LinkedHashMap<>();
            block.put("epfNo", emp != null ? emp.getEpfNo().trim() : epf);
            String name = emp == null ? (rows.isEmpty() ? "" : trim(rows.get(0).getEmployeeName()))
                    : (trim(emp.getFirstName()) + " " + trim(emp.getLastName())).trim();
            block.put("employeeName", name);
            block.put("homePlant", emp == null ? "" : plantCodeOf(emp.getPlantCode()));
            block.put("businessCenter", emp == null ? "" : trim(emp.getBusinessCenter()));
            block.put("days", days);
            block.put("totalDays", total);
            block.put("normalDays", normal);
            block.put("sundayPoyaDays", sundayPoya);
            block.put("statutoryDays", statutory);
            block.put("nightDays", night);
            block.put("dayOffDays", dayOff);
            block.put("totalHours", round2(hours));
            block.put("otHours", round2(ot));
            block.put("additions", adds);
            block.put("deductions", deds);
            block.put("totalAdditions", round2(adds.stream().mapToDouble(l -> (Double) l.get("amount")).sum()));
            block.put("totalDeductions", round2(deds.stream().mapToDouble(l -> (Double) l.get("amount")).sum()));
            result.add(block);
        }
        result.sort(Comparator.comparingLong((Map<String, Object> b) -> ReportController.etfMemberNumber(String.valueOf(b.get("epfNo"))))
                .thenComparing(b -> String.valueOf(b.get("epfNo"))));
        return result;
    }

    private static String rowPlant(Attendance a) {
        return a.getPlantCode() == null || a.getPlantCode().isBlank() ? a.getCustomerCode() : a.getPlantCode();
    }

    // "130013 / RIDIGAMA" -> "130013"
    private static String plantCodeOf(String value) {
        String v = trim(value).toUpperCase();
        int cut = v.indexOf('/');
        if (cut >= 0) v = v.substring(0, cut);
        cut = v.indexOf(' ');
        if (cut >= 0) v = v.substring(0, cut);
        return v.trim();
    }

    private static String twoDigits(String month) {
        String m = trim(month);
        try { return String.format("%02d", Integer.parseInt(m)); } catch (NumberFormatException e) { return m; }
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
