package com.hsb.hris.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.hsb.hris.controller.master.AdditionMasterController;
import com.hsb.hris.controller.master.DeductionMasterController;
import com.hsb.hris.entity.AdditionMaster;
import com.hsb.hris.entity.DeductionMaster;
import com.hsb.hris.entity.StatutoryHoliday;
import com.hsb.hris.service.ApprovalService;
import com.hsb.hris.service.master.EmployeeService;
import com.hsb.hris.service.transaction.StatutoryHolidayService;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Pending approvals: Super Admin sees and decides all requests; other users see their own. */
@RestController
@RequestMapping("/api/approvals")
public class ApprovalController {

    private final ApprovalService approvals;
    private final StatutoryHolidayService holidays;
    private final EmployeeService employees;
    private final AdditionMasterController additionTypes;
    private final DeductionMasterController deductionTypes;

    public ApprovalController(ApprovalService approvals, StatutoryHolidayService holidays, EmployeeService employees,
                              @Lazy AdditionMasterController additionTypes, @Lazy DeductionMasterController deductionTypes) {
        this.approvals = approvals;
        this.holidays = holidays;
        this.employees = employees;
        this.additionTypes = additionTypes;
        this.deductionTypes = deductionTypes;
    }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(value = "status", required = false, defaultValue = "PENDING") String status) {
        boolean superAdmin = ApprovalService.isSuperAdmin();
        String user = ApprovalService.auth() == null ? "" : ApprovalService.auth().getName();
        return approvals.list(status, superAdmin, user);
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<?> approve(@PathVariable String id, @RequestBody(required = false) Map<String, String> body) {
        if (!ApprovalService.isSuperAdmin()) return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Only a Super Admin can approve.");
        Map<String, Object> request = approvals.find(id).orElse(null);
        if (request == null) return ResponseEntity.notFound().build();
        if (!"PENDING".equals(request.get("status"))) return ResponseEntity.badRequest().body("This request is already " + request.get("status") + ".");
        try {
            apply(String.valueOf(request.get("type")), String.valueOf(request.get("payload")));
        } catch (Exception ex) {
            return ResponseEntity.badRequest().body("The change could not be applied: " + ex.getMessage());
        }
        approvals.decide(id, "APPROVED", body == null ? null : body.get("note"));
        return ResponseEntity.ok(approvals.find(id).orElse(request));
    }

    @PostMapping("/{id}/reject")
    public ResponseEntity<?> reject(@PathVariable String id, @RequestBody(required = false) Map<String, String> body) {
        if (!ApprovalService.isSuperAdmin()) return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Only a Super Admin can reject.");
        Map<String, Object> request = approvals.find(id).orElse(null);
        if (request == null) return ResponseEntity.notFound().build();
        if (!"PENDING".equals(request.get("status"))) return ResponseEntity.badRequest().body("This request is already " + request.get("status") + ".");
        approvals.decide(id, "REJECTED", body == null ? null : body.get("note"));
        return ResponseEntity.ok(approvals.find(id).orElse(request));
    }

    /** Applies the saved change exactly as the original screen would have (the approver is a Super Admin). */
    void apply(String type, String payload) throws Exception {
        JsonNode node = ApprovalService.JSON.readTree(payload);
        switch (type) {
            case ApprovalService.STAT_HOLIDAY_SAVE -> holidays.saveHoliday(ApprovalService.JSON.treeToValue(node, StatutoryHoliday.class));
            case ApprovalService.STAT_HOLIDAY_DELETE -> holidays.deleteHoliday(LocalDate.parse(node.path("holidayDate").asText()));
            case ApprovalService.EMPLOYEE_SALARY -> {
                String epf = node.path("epfNo").asText();
                double salary = node.path("basicSalary").asDouble();
                var employee = employees.findById(epf).orElseThrow(() -> new IllegalArgumentException("Employee " + epf + " no longer exists"));
                employee.setBasicSalary(salary);
                employees.save(employee);
            }
            case ApprovalService.ADDITION_TYPE_SAVE -> {
                String id = node.path("id").asText("");
                AdditionMaster entity = ApprovalService.JSON.treeToValue(node.path("entity"), AdditionMaster.class);
                if (id.isEmpty()) additionTypes.create(entity); else additionTypes.update(id, entity);
            }
            case ApprovalService.ADDITION_TYPE_DELETE -> additionTypes.delete(node.path("id").asText());
            case ApprovalService.DEDUCTION_TYPE_SAVE -> {
                String id = node.path("id").asText("");
                DeductionMaster entity = ApprovalService.JSON.treeToValue(node.path("entity"), DeductionMaster.class);
                if (id.isEmpty()) deductionTypes.create(entity); else deductionTypes.update(id, entity);
            }
            case ApprovalService.DEDUCTION_TYPE_DELETE -> deductionTypes.delete(node.path("id").asText());
            default -> throw new IllegalArgumentException("Unknown request type " + type);
        }
    }
}
