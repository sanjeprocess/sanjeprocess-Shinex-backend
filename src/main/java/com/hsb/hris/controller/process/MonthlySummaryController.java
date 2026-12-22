package com.hsb.hris.controller.process;

import com.hsb.hris.entity.*;
import com.hsb.hris.entity.id.AttSummaryId;
import com.hsb.hris.repository.*;
import com.hsb.hris.security.BusinessCenterScope;
import com.hsb.hris.service.transaction.StatutoryHolidayService;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/process/monthly-summary")
public class MonthlySummaryController {
    private final EmployeeRepository employees;
    private final TAdditionRepository additions;
    private final TDeductionRepository deductions;
    private final TLoanRepository loans;
    private final AttendanceSummaryRepository summaries;
    private final AdditionMasterRepository additionMasters;
    private final DeductionMasterRepository deductionMasters;
    private final AttendanceRepository attendanceRepo;
    private final PlantRepository plantRepo;
    private final SectionRepository sectionRepo;
    private final StatutoryHolidayService statutoryHolidays;
    private final DeductionTransactionRepository deductionTransactions;

    public MonthlySummaryController(EmployeeRepository employees, TAdditionRepository additions,
                                    TDeductionRepository deductions, TLoanRepository loans,
                                    AttendanceSummaryRepository summaries, AdditionMasterRepository additionMasters,
                                    DeductionMasterRepository deductionMasters, AttendanceRepository attendanceRepo,
                                    PlantRepository plantRepo, SectionRepository sectionRepo,
                                    StatutoryHolidayService statutoryHolidays,
                                    DeductionTransactionRepository deductionTransactions) {
        this.deductionTransactions = deductionTransactions;
        this.employees = employees; this.additions = additions; this.deductions = deductions;
        this.loans = loans; this.summaries = summaries; this.additionMasters = additionMasters;
        this.deductionMasters = deductionMasters; this.attendanceRepo = attendanceRepo;
        this.plantRepo = plantRepo; this.sectionRepo = sectionRepo;
        this.statutoryHolidays = statutoryHolidays;
    }

    @GetMapping
    public Map<String, Object> summary(@RequestParam String epfNo, @RequestParam String year,
                                       @RequestParam String month) {
        BusinessCenterScope.assertEmployee(epfNo);
        String epf = epfNo.trim(), yr = year.trim(), mo = String.format("%02d", Integer.parseInt(month.trim()));
        Employee employee = employees.findByTrimmedEpfNo(epf).orElseThrow();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("epfNo", epf);
        result.put("empName", ((employee.getFirstName() == null ? "" : employee.getFirstName()) + " " +
                (employee.getLastName() == null ? "" : employee.getLastName())).trim());
        result.put("businessCenter", employee.getBusinessCenter() == null ? "" : employee.getBusinessCenter().trim());
        result.put("plantCode", employee.getPlantCode() == null ? "" : employee.getPlantCode().trim());
        result.put("sectionCode", employee.getSectionCode() == null ? "" : employee.getSectionCode().trim());

        double basicSalary = value(employee.getBasicSalary());
        if (employee.getSectionCode() != null && !employee.getSectionCode().trim().isEmpty()) {
            String sCode = employee.getSectionCode().trim();
            Section sec = sectionRepo.findAll().stream()
                    .filter(s -> s.getSectionCode() != null && (s.getSectionCode().trim().equalsIgnoreCase(sCode) || (s.getSectionName() != null && s.getSectionName().trim().equalsIgnoreCase(sCode))))
                    .findFirst().orElse(null);
            if (sec != null && sec.getBasicSalary() != null && sec.getBasicSalary() > 0) {
                basicSalary = sec.getBasicSalary();
            }
        }
        result.put("basicSalary", basicSalary);

        // Allowances & Additions
        Map<String, AdditionMaster> addMasters = additionMasters.findAll().stream()
                .filter(a -> a.getAdditionCode() != null)
                .collect(Collectors.toMap(a -> a.getAdditionCode().trim(), a -> a, (a, b) -> a));
        List<Map<String, Object>> addRows = additions.findAll().stream()
                .filter(a -> a.getEpfNo() != null && a.getAddYear() != null
                        && epf.equals(a.getEpfNo().trim()) && yr.equals(a.getAddYear().trim())
                        && a.getAddMonth() != null && mo.equals(String.format("%02d", a.getAddMonth().intValue())))
                .map(a -> {
                    AdditionMaster master = addMasters.get(a.getAddCode().trim());
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("code", a.getAddCode().trim());
                    row.put("name", master == null ? a.getAddCode().trim() : master.getAdditionName());
                    row.put("amount", value(a.getAddAmount()));
                    row.put("addEpf", master != null && "Y".equalsIgnoreCase(master.getAddToEpf()));
                    row.put("addToBasic", master != null && "Y".equalsIgnoreCase(master.getAddToBasic()));
                    // Day Off additions are paid per day at the master value; days are stored or derived from the amount
                    boolean dayOff = isDayOffAddition(master);
                    row.put("dayOff", dayOff);
                    if (dayOff) {
                        double rate = master.getAdditionValue() == null ? 0 : master.getAdditionValue();
                        double days = a.getAddDays() != null ? a.getAddDays() : (rate > 0 ? value(a.getAddAmount()) / rate : 0);
                        row.put("days", Math.round(days * 100.0) / 100.0);
                        row.put("rate", rate);
                    }
                    return row;
                }).toList();
        result.put("additions", addRows);

        double totalAdditions = addRows.stream().mapToDouble(r -> (Double) r.get("amount")).sum();
        double epfQualifyingAdditions = addRows.stream()
                .filter(r -> Boolean.TRUE.equals(r.get("addEpf")))
                .mapToDouble(r -> (Double) r.get("amount")).sum();

        // Deductions
        Map<String, DeductionMaster> dedMasters = deductionMasters.findAll().stream()
                .filter(d -> d.getDudCode() != null)
                .collect(Collectors.toMap(d -> d.getDudCode().trim(), d -> d, (a, b) -> a));
        List<Map<String, Object>> dedRows = deductions.findAll().stream()
                .filter(d -> d.getEpfNo() != null && d.getAddYear() != null && d.getAddMonth() != null
                        && epf.equals(d.getEpfNo().trim()) && yr.equals(d.getAddYear().trim()) && mo.equals(d.getAddMonth().trim()))
                .map(d -> {
                    DeductionMaster master = dedMasters.get(d.getDidCode().trim());
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("code", d.getDidCode().trim());
                    row.put("name", master == null ? d.getDidCode().trim() : master.getDudName());
                    row.put("amount", value(d.getDidAmount()));
                    return row;
                }).toList();
        result.put("deductions", dedRows);

        // Loans / Advances
        List<Map<String, Object>> advances = loans.findAll().stream()
                .filter(l -> l.getEpfNo() != null && epf.equals(l.getEpfNo().trim()))
                .map(l -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("loanId", l.getLoanId().trim());
                    row.put("amount", value(l.getLoanAmount()));
                    return row;
                }).toList();
        result.put("advances", advances);
        double totalLoanAdvances = advances.stream().mapToDouble(l -> (Double) l.get("amount")).sum();

        // Attendance logs calculation
        List<Attendance> monthlyAttList = attendanceRepo.findByEpfNoAndAttYearAndAttMonth(epf, yr, mo);
        double attDaysCome = 0;
        double attNormalDays = 0;
        double attPoyaDays = 0;
        double attSpecialDays = 0;
        double attNightDays = 0;
        double attNightNormalDays = 0;
        double attDayOffDays = 0;
        double attOtHours = 0;
        double attDayAllowance = 0;
        double attNightAllowance = 0;
        double attPoyaRowExtra = 0;
        double attPoyaDaysNoExtra = 0;
        double attMealValue = 0;
        // A statutory holiday an eligible employee worked is paid on the statutory holiday line only, not as a normal day
        Set<LocalDate> statutoryDates = new HashSet<>();
        if (StatutoryHolidayService.isEligible(employee) && monthlyAttList != null && !monthlyAttList.isEmpty()) {
            for (StatutoryHoliday h : statutoryHolidays.holidaysForMonth(yr, mo)) statutoryDates.add(h.getHolidayDate());
        }
        double attStatutoryDays = 0;

        for (Attendance a : monthlyAttList) {
            boolean statutoryDay = a.getDayIn() != null && statutoryDates.contains(a.getDayIn());
            double dayWeight = (a.getHalfDay() != null && (a.getHalfDay() == 1.0 || a.getHalfDay() == 0.5)) ? 0.5 : 1.0;
            attDaysCome += dayWeight;
            if ("Y".equalsIgnoreCase(a.getSaturdayPoya())) {
                attPoyaDays += dayWeight;
                if (a.getSundayPoyaExtra() != null && a.getSundayPoyaExtra() > 0) attPoyaRowExtra += a.getSundayPoyaExtra();
                else attPoyaDaysNoExtra += dayWeight;
            } else if (statutoryDay) {
                attStatutoryDays += dayWeight;
            } else if ("Y".equalsIgnoreCase(a.getSpecialDay())) {
                attSpecialDays += dayWeight;
            } else {
                attNormalDays += dayWeight;
            }

            if ("Y".equalsIgnoreCase(a.getNightShift()) || "Y".equalsIgnoreCase(a.getFullNight())) {
                attNightDays += dayWeight;
                // Night shift days paid as normal days; the pay sheet shows them on the Night line
                if (!"Y".equalsIgnoreCase(a.getSaturdayPoya()) && !"Y".equalsIgnoreCase(a.getDayOff()) && !statutoryDay) attNightNormalDays += dayWeight;
                if (a.getNightAllowance() != null && a.getNightAllowance() > 0) {
                    attNightAllowance += a.getNightAllowance();
                }
            }

            // Day off days are paid as normal days at the basic day rate; the pay sheet shows them on the Day Off line
            if ("Y".equalsIgnoreCase(a.getDayOff()) && !"Y".equalsIgnoreCase(a.getSaturdayPoya()) && !statutoryDay) attDayOffDays += dayWeight;
            if (a.getTotalOt() != null && a.getTotalOt() > 0) attOtHours += a.getTotalOt();
            if (a.getDayAllowance() != null && a.getDayAllowance() > 0) attDayAllowance += a.getDayAllowance();
            if (a.getTotalMealValue() != null && a.getTotalMealValue() > 0) attMealValue += a.getTotalMealValue();
        }

        // Attendance summary
        AttendanceSummary attendance = summaries.findById(new AttSummaryId(yr, mo, epf)).orElse(null);
        Map<String, Object> attendanceData = new LinkedHashMap<>();
        double workingDays = 0, otHours = 0, dayAllowance = value(employee.getDayAllowance()),
                nightAllowanceRate = value(employee.getNightAllowance()),
                mealValue = 0, otAmount = 0;

        if (monthlyAttList != null && !monthlyAttList.isEmpty()) {
            workingDays = attDaysCome;
            otHours = attOtHours;
            if (attendance != null && attendance.getDayRate() != null && attendance.getDayRate() > 0) dayAllowance = attendance.getDayRate();
            else if (attDayAllowance > 0) dayAllowance = attDayAllowance;
            if (attendance != null && attendance.getNightRate() != null && attendance.getNightRate() > 0) nightAllowanceRate = attendance.getNightRate();
            mealValue = attMealValue > 0 ? attMealValue : (attendance != null ? value(attendance.getTotalMealValue()) : 0);
        } else if (attendance != null) {
            workingDays = value(attendance.getNormalShift());
            otHours = value(attendance.getOt1Hours()) + value(attendance.getOt2Hours());
            if (attendance.getDayRate() != null && attendance.getDayRate() > 0) dayAllowance = attendance.getDayRate();
            if (attendance.getNightRate() != null && attendance.getNightRate() > 0) nightAllowanceRate = attendance.getNightRate();
            mealValue = value(attendance.getTotalMealValue());
        } else {
            workingDays = attDaysCome;
            otHours = attOtHours;
            if (attDayAllowance > 0) dayAllowance = attDayAllowance;
            if (attMealValue > 0) mealValue = attMealValue;
        }

        // Day Type Rates & Amounts (Daily rate: basicSalary is the per-day rate)
        // Sunday Poya days are paid on their own line, never also as normal days
        double normalDays = attNormalDays + attSpecialDays > 0 ? attNormalDays + attSpecialDays : Math.max(0, workingDays - attPoyaDays - attStatutoryDays);
        double normalRate = basicSalary > 0 ? basicSalary : 0;
        double normalAmount = Math.round(normalDays * normalRate * 100.0) / 100.0;

        double poyaDays = attPoyaDays;
        double poyaRate = Math.round(normalRate * 1.5 * 100.0) / 100.0;
        double poyaAmount = 0.0;
        if (poyaDays > 0) {
            if (attendance != null && attendance.getSundayPoyaExtra() != null && attendance.getSundayPoyaExtra() > 0) {
                // Monthly summary holds a per-day value
                poyaAmount = Math.round(poyaDays * attendance.getSundayPoyaExtra() * 100.0) / 100.0;
            } else {
                // Each row's extra is that day's amount; rows without one use the employee value or 1.5x rate
                double fallback = value(employee.getSundayPoyaExtra()) > 0 ? value(employee.getSundayPoyaExtra()) : poyaRate;
                poyaAmount = Math.round((attPoyaRowExtra + attPoyaDaysNoExtra * fallback) * 100.0) / 100.0;
            }
            poyaRate = Math.round(poyaAmount / poyaDays * 100.0) / 100.0;
        }

        double nightDays = attNightDays;
        double nightRate = nightAllowanceRate > 0 ? nightAllowanceRate : (employee.getNightAllowance() != null ? employee.getNightAllowance() : 0.0);
        double nightAmount = 0.0;
        if (nightDays > 0) {
            if (attNightAllowance > 0) {
                nightAmount = attNightAllowance;
            } else if (nightRate > 0) {
                nightAmount = Math.round(nightDays * nightRate * 100.0) / 100.0;
            }
        }

        // On a statutory holiday the day value covers 9 hours; hours after that are holiday OT at (Daily Rate / 9) x 2,
        // paid on the statutory holiday line. The OT saved on those days leaves the normal OT.
        List<StatutoryHoliday> monthHolidays = monthlyAttList == null || monthlyAttList.isEmpty() ? List.of() : statutoryHolidays.holidaysForMonth(yr, mo);
        double statutoryOtHours = StatutoryHolidayService.holidayOtHours(employee, monthHolidays, monthlyAttList);
        double statutoryOtRate = StatutoryHolidayService.holidayOtRate(normalRate);
        double statutoryOtAmount = StatutoryHolidayService.holidayOtAmount(statutoryOtHours, normalRate);
        otHours = Math.max(0, otHours - Math.min(otHours, StatutoryHolidayService.holidayRowsOt(employee, monthHolidays, monthlyAttList)));

        // For a normal 8-hour working day, OT is paid at 1.5 times the hourly rate:
        double hourlyRate = normalRate > 0 ? (normalRate / 8.0) : 0;
        double otRate1_5 = Math.round(hourlyRate * 1.5 * 100.0) / 100.0;
        if (otHours > 0 && normalRate > 0) {
            otAmount = com.hsb.hris.service.OtPay.amount(otHours, otRate1_5);   // by the minute
        } else {
            otAmount = 0.0;
        }

        // Statutory holidays: per holiday, eligible employees get the Working or Not Working value
        StatutoryHolidayService.EmployeePay statutoryPay = statutoryHolidays.computeForEmployee(employee, yr, mo, monthlyAttList);
        double statutoryHolidayCount = statutoryPay.count;
        double statutoryHolidayAmount = Math.round((statutoryPay.total + statutoryOtAmount) * 100.0) / 100.0;

        attendanceData.put("workingDays", workingDays);
        attendanceData.put("normalDays", normalDays);
        attendanceData.put("normalRate", normalRate);
        attendanceData.put("normalAmount", normalAmount);
        attendanceData.put("poyaDays", poyaDays);
        attendanceData.put("poyaRate", poyaRate);
        attendanceData.put("poyaAmount", poyaAmount);
        attendanceData.put("nightDays", nightDays);
        attendanceData.put("nightRate", nightRate);
        attendanceData.put("nightAmount", nightAmount);
        attendanceData.put("otHours", otHours);
        attendanceData.put("otRate", otRate1_5);
        attendanceData.put("otAmount", otAmount);
        attendanceData.put("dayAllowance", dayAllowance);
        attendanceData.put("nightAllowance", nightAmount);
        attendanceData.put("poyaDayExtra", poyaAmount);
        attendanceData.put("mealValue", mealValue);
        attendanceData.put("statutoryHolidayCount", statutoryHolidayCount);
        attendanceData.put("statutoryHolidayAmount", statutoryHolidayAmount);
        attendanceData.put("statutoryHolidays", statutoryPay.lines);
        attendanceData.put("statutoryOtHours", statutoryOtHours);
        attendanceData.put("statutoryOtRate", statutoryOtRate);
        attendanceData.put("statutoryOtAmount", statutoryOtAmount);
        result.put("attendance", attendanceData);

        // Pay Advice components (Generated_Pay_Advice_v2 layout)
        double grossSalary = Math.round((normalAmount + nightAmount + poyaAmount + otAmount + dayAllowance + totalAdditions + statutoryHolidayAmount) * 100.0) / 100.0;

        // EPF 8%
        // As on the salary sheet: EPF is charged on normal and Sunday Poya pay
        // Statutory holiday Working / Not Working value is pay for the day, so EPF is charged on it; holiday OT is not
        double epfBase = normalAmount + poyaAmount + epfQualifyingAdditions + statutoryPay.total;
        double epf8 = Math.round(epfBase * 0.08 * 100.0) / 100.0;
        double epf12 = Math.round(epfBase * 0.12 * 100.0) / 100.0;
        double etf3 = Math.round(epfBase * 0.03 * 100.0) / 100.0;

        // Specific deductions
        double advanceDeduction = 0;
        double telephoneDeduction = 0;
        double mealDeduction = mealValue;
        double absentDeduction = 0;
        double loanDeduction = totalLoanAdvances;
        double deathDonation = (employee.getDethDenotion() != null && employee.getDethDenotion()) ? 100.0 : 0.0;
        double otherDeductions = 0;

        for (Map<String, Object> d : dedRows) {
            String name = String.valueOf(d.get("name")).toLowerCase();
            double amt = (Double) d.get("amount");
            if (name.contains("advance")) advanceDeduction += amt;
            else if (name.contains("telephone") || name.contains("phone")) telephoneDeduction += amt;
            else if (name.contains("meal") || name.contains("food")) mealDeduction += amt;
            else if (name.contains("absent")) absentDeduction += amt;
            else if (name.contains("loan")) loanDeduction += amt;
            else if (name.contains("death") || name.contains("donation")) deathDonation += amt;
            else otherDeductions += amt;
        }

        // Uniform: this month's cut from Deduction Transactions, the same amount as the salary sheet Uniform column
        double uniformDeduction = uniformCut(epf, yr, mo);

        double totalDeductions = Math.round((epf8 + advanceDeduction + telephoneDeduction + mealDeduction +
                absentDeduction + loanDeduction + deathDonation + otherDeductions + uniformDeduction) * 100.0) / 100.0;

        if (attendance != null && attendance.getTotalDeduction() != null && attendance.getTotalDeduction() > 0) {
            totalDeductions = attendance.getTotalDeduction();
        }

        // Day Off additions are paid separately (DAY OFF sheet) after their EPF: in Gross, not in Net - same as the salary sheet
        double dayOffPaidSeparately = com.hsb.hris.service.ExcelStyleSalaryService.dayOffPaidSeparately(
                addRows.stream().filter(r -> Boolean.TRUE.equals(r.get("dayOff"))).mapToDouble(r -> (Double) r.get("amount")).sum(),
                addRows.stream().filter(r -> Boolean.TRUE.equals(r.get("dayOff")) && Boolean.TRUE.equals(r.get("addEpf")))
                        .mapToDouble(r -> (Double) r.get("amount")).sum());
        result.put("dayOffPaidSeparately", dayOffPaidSeparately);
        double netSalary = Math.round((grossSalary - totalDeductions - dayOffPaidSeparately) * 100.0) / 100.0;
        if (attendance != null && attendance.getNetSalary() != null && attendance.getNetSalary() > 0) {
            netSalary = attendance.getNetSalary();
        }

        // Structure payslip totals
        result.put("normalDays", normalDays);
        result.put("normalRate", normalRate);
        result.put("normalAmount", normalAmount);
        result.put("poyaDays", poyaDays);
        result.put("poyaRate", poyaRate);
        result.put("poyaAmount", poyaAmount);
        result.put("nightDays", nightDays);
        result.put("nightRate", nightRate);
        result.put("nightAmount", nightAmount);
        result.put("nightAllowance", nightAmount);
        result.put("nightNormalDays", Math.min(attNightNormalDays, normalDays));
        result.put("dayOffDays", Math.min(attDayOffDays, normalDays));
        result.put("statutoryWorkedDays", attStatutoryDays);
        result.put("poyaDayExtra", poyaAmount);
        result.put("overtimeHours", otHours);
        result.put("overtimeRate", otRate1_5);
        result.put("overtimeAmount", otAmount);
        result.put("dayAllowance", dayAllowance);
        result.put("statutoryHolidayAmount", statutoryHolidayAmount);
        result.put("statutoryOtHours", statutoryOtHours);
        result.put("totalOtHours", otHours + statutoryOtHours);
        result.put("statutoryOtRate", statutoryOtRate);
        result.put("statutoryOtAmount", statutoryOtAmount);
        result.put("totalAdditions", totalAdditions);
        result.put("grossSalary", grossSalary);

        result.put("epf8", epf8);
        result.put("advanceDeduction", advanceDeduction);
        result.put("telephoneDeduction", telephoneDeduction);
        result.put("mealDeduction", mealDeduction);
        result.put("absentDeduction", absentDeduction);
        result.put("loanDeduction", loanDeduction);
        result.put("deathDonation", deathDonation);
        result.put("uniformDeduction", uniformDeduction);
        result.put("totalDeductions", totalDeductions);
        result.put("netSalary", netSalary);

        result.put("epf12", epf12);
        result.put("etf3", etf3);

        // Feature 7: Multi-plant split: query plants worked during the reporting month
        Map<String, Long> plantDaysMap = new LinkedHashMap<>();
        for (Attendance a : monthlyAttList) {
            String pCode = a.getPlantCode() == null ? "" : a.getPlantCode().trim();
            if (!pCode.isEmpty()) {
                plantDaysMap.put(pCode, plantDaysMap.getOrDefault(pCode, 0L) + 1);
            }
        }

        if (plantDaysMap.isEmpty()) {
            String employeePlant = employee.getPlantCode() == null ? "" : employee.getPlantCode().trim();
            if (!employeePlant.isEmpty() && workingDays > 0) {
                plantDaysMap.put(employeePlant, Math.round(workingDays));
            }
        }

        Map<String, Plant> plantMasterMap = plantRepo.findAll().stream()
                .filter(p -> p.getCustCode() != null)
                .collect(Collectors.toMap(p -> p.getCustCode().trim(), p -> p, (a, b) -> a));

        List<Map<String, Object>> plantsWorked = new ArrayList<>();
        for (Map.Entry<String, Long> entry : plantDaysMap.entrySet()) {
            Map<String, Object> p = new LinkedHashMap<>();
            String pCode = entry.getKey();
            Plant plantObj = plantMasterMap.get(pCode);
            p.put("plantCode", pCode);
            p.put("plantName", plantObj != null && plantObj.getCustName() != null ? plantObj.getCustName() : pCode);
            p.put("daysWorked", entry.getValue());
            plantsWorked.add(p);
        }
        result.put("plantsWorked", plantsWorked);

        return result;
    }

    @PostMapping("/sync")
    public Map<String, Object> syncMonthlySummary(@RequestParam String year, @RequestParam String month) {
        String yr = year.trim();
        String mo = String.format("%02d", Integer.parseInt(month.trim()));
        List<Employee> allEmps = employees.findAll().stream().filter(BusinessCenterScope::isVisible).toList();
        int count = 0;
        double totalDays = 0;
        double totalOt = 0;

        for (Employee emp : allEmps) {
            String epf = emp.getEpfNo() != null ? emp.getEpfNo().trim() : "";
            if (epf.isEmpty()) continue;
            String plantCode = emp.getPlantCode() == null ? "" : emp.getPlantCode().trim();
            String businessCenter = emp.getBusinessCenter() == null ? "" : emp.getBusinessCenter().trim();
            if (plantCode.isEmpty() || businessCenter.isEmpty()) continue;

            List<Attendance> attList = attendanceRepo.findByEpfNoAndAttYearAndAttMonth(epf, yr, mo);
            double empPresentDays = 0;
            double empOt = 0;
            for (Attendance a : attList) {
                double weight = (a.getHalfDay() != null && (a.getHalfDay() == 1.0 || a.getHalfDay() == 0.5)) ? 0.5 : 1.0;
                empPresentDays += weight;
                if (a.getTotalOt() != null && a.getTotalOt() > 0) empOt += a.getTotalOt();
            }

            AttSummaryId id = new AttSummaryId(yr, mo, epf);
            AttendanceSummary summary = summaries.findById(id).orElse(new AttendanceSummary());
            summary.setAttYear(yr);
            summary.setAttMonth(mo);
            summary.setEpfNo(epf);
            String fullName = ((emp.getFirstName() == null ? "" : emp.getFirstName()) + " " + (emp.getLastName() == null ? "" : emp.getLastName())).trim();
            summary.setEmpName(fullName.isEmpty() ? epf : fullName);
            summary.setPlantCode(plantCode);
            summary.setBusinessCenter(businessCenter);
            double basicSal = emp.getBasicSalary() != null ? emp.getBasicSalary() : 0.0;
            if (emp.getSectionCode() != null && !emp.getSectionCode().trim().isEmpty()) {
                String sCode = emp.getSectionCode().trim();
                Section sec = sectionRepo.findAll().stream()
                        .filter(s -> s.getSectionCode() != null && (s.getSectionCode().trim().equalsIgnoreCase(sCode) || (s.getSectionName() != null && s.getSectionName().trim().equalsIgnoreCase(sCode))))
                        .findFirst().orElse(null);
                if (sec != null && sec.getBasicSalary() != null && sec.getBasicSalary() > 0) {
                    basicSal = sec.getBasicSalary();
                }
            }
            double hrRate = basicSal > 0 ? (basicSal / 8.0) : 0.0;
            double otRate = Math.round(hrRate * 1.5 * 100.0) / 100.0;
            double otTotal = com.hsb.hris.service.OtPay.amount(empOt, otRate);
            summary.setNormalShift(empPresentDays);
            summary.setOt1Hours(empOt);
            summary.setOt1Rate(otRate);
            summary.setOt1Total(otTotal);
            summaries.save(summary);

            count++;
            totalDays += empPresentDays;
            totalOt += empOt;
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("success", true);
        resp.put("processedEmployees", count);
        resp.put("totalDays", totalDays);
        resp.put("totalOtHours", totalOt);
        resp.put("year", yr);
        resp.put("month", mo);
        return resp;
    }

    // Active uniform deduction transactions of the employee whose Start - End covers the month
    private double uniformCut(String epf, String yr, String mo) {
        LocalDate monthStart = LocalDate.of(Integer.parseInt(yr), Integer.parseInt(mo), 1);
        LocalDate monthEnd = monthStart.withDayOfMonth(monthStart.lengthOfMonth());
        Map<String, DeductionMaster> masters = new HashMap<>();
        for (DeductionMaster m : deductionMasters.findAll()) {
            if (m.getDudCode() != null) masters.putIfAbsent(m.getDudCode().trim().toUpperCase(), m);
        }
        double total = 0;
        for (DeductionTransaction dt : deductionTransactions.findAll()) {
            if (dt.getEpfNo() == null || !epf.equalsIgnoreCase(dt.getEpfNo().trim()) || dt.getMonthlyCut() == null) continue;
            if (dt.getStatus() == null || !"ACTIVE".equalsIgnoreCase(dt.getStatus().trim())) continue;
            if ((dt.getStartDate() != null && dt.getStartDate().isAfter(monthEnd)) || (dt.getEndDate() != null && dt.getEndDate().isBefore(monthStart))) continue;
            if (com.hsb.hris.service.ExcelStyleSalaryService.isUniformTransaction(dt, masters)) total += dt.getMonthlyCut().doubleValue();
        }
        return Math.round(total * 100.0) / 100.0;
    }

    private double value(Double number) { return number == null ? 0d : number; }

    private static boolean isDayOffAddition(AdditionMaster master) {
        if (master == null || master.getAdditionName() == null) return false;
        String name = master.getAdditionName().toLowerCase().replaceAll("[^a-z]", "");
        return name.equals("dayoff") || name.startsWith("dayoff");
    }
}
