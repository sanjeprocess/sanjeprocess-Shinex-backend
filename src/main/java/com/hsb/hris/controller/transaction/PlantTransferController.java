package com.hsb.hris.controller.transaction;


import com.hsb.hris.security.BusinessCenterScope;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping({"/api/plant-transfers", "/api/transaction/plant-transfers"})
public class PlantTransferController {

    public static class PlantTransferDto {
        private String id;
        private String epfNo;
        private String employeeName;
        private String fromPlant;
        private String toPlant;
        private String transferDate;
        private String endDate;
        private Integer daysWorked;
        private String profitCenter;
        private String transferType;
        private String status;
        private String workDetails;
        private String businessCenter;
        private String createdAt;

        public PlantTransferDto() {}

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }

        public String getEpfNo() { return epfNo; }
        public void setEpfNo(String epfNo) { this.epfNo = epfNo; }

        public String getEmployeeName() { return employeeName; }
        public void setEmployeeName(String employeeName) { this.employeeName = employeeName; }

        public String getFromPlant() { return fromPlant; }
        public void setFromPlant(String fromPlant) { this.fromPlant = fromPlant; }

        public String getToPlant() { return toPlant; }
        public void setToPlant(String toPlant) { this.toPlant = toPlant; }

        public String getTransferDate() { return transferDate; }
        public void setTransferDate(String transferDate) { this.transferDate = transferDate; }

        public String getEndDate() { return endDate; }
        public void setEndDate(String endDate) { this.endDate = endDate; }

        public Integer getDaysWorked() { return daysWorked; }
        public void setDaysWorked(Integer daysWorked) { this.daysWorked = daysWorked; }

        public String getProfitCenter() { return profitCenter; }
        public void setProfitCenter(String profitCenter) { this.profitCenter = profitCenter; }

        public String getTransferType() { return transferType; }
        public void setTransferType(String transferType) { this.transferType = transferType; }

        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }

        public String getWorkDetails() { return workDetails; }
        public void setWorkDetails(String workDetails) { this.workDetails = workDetails; }

        public String getBusinessCenter() { return businessCenter; }
        public void setBusinessCenter(String businessCenter) { this.businessCenter = businessCenter; }

        public String getCreatedAt() { return createdAt; }
        public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    }

    // Saved in TBL_T_Plant_Transfer; the in-memory map is used only if the table cannot be reached
    private static final Map<String, PlantTransferDto> transferStore = new ConcurrentHashMap<>();
    private final com.hsb.hris.service.PlantTransferStore store;

    public PlantTransferController(com.hsb.hris.service.PlantTransferStore store) {
        this.store = store;
    }

    private List<PlantTransferDto> all() {
        try {
            // date rules first: finished temporary transfers return, due permanent transfers apply
            store.applyDueChanges(java.time.LocalDate.now());
            return store.list();
        } catch (Exception ex) {
            return new ArrayList<>(transferStore.values());
        }
    }

    private PlantTransferDto find(String id) {
        try {
            return store.get(id).orElse(null);
        } catch (Exception ex) {
            return transferStore.get(id.trim());
        }
    }

    private void persist(PlantTransferDto dto) {
        try {
            store.save(dto);
        } catch (Exception ex) {
            transferStore.put(dto.getId().trim(), dto);
        }
    }

    @GetMapping
    public List<PlantTransferDto> list(@RequestParam(value = "businessCenter", required = false) String businessCenter) {
        List<PlantTransferDto> list = all();
        if (businessCenter != null && !businessCenter.isBlank() && !"ALL".equalsIgnoreCase(businessCenter.trim())) {
            return list.stream().filter(t -> BusinessCenterScope.sameCenter(t.getBusinessCenter(), businessCenter)).toList();
        }
        return list;
    }

    @GetMapping("/{id}")
    public ResponseEntity<PlantTransferDto> get(@PathVariable String id) {
        PlantTransferDto dto = find(id.trim());
        if (dto != null) return ResponseEntity.ok(dto);
        return ResponseEntity.notFound().build();
    }

    @PostMapping
    public ResponseEntity<PlantTransferDto> create(@RequestBody PlantTransferDto dto) {
        if (dto.getId() == null || dto.getId().isBlank()) {
            dto.setId("tr-" + UUID.randomUUID().toString().substring(0, 8));
        }
        if (dto.getCreatedAt() == null) {
            dto.setCreatedAt(new java.util.Date().toString());
        }
        // a permanent transfer has no end date
        if (com.hsb.hris.service.PlantTransferStore.isPermanent(dto.getTransferType())) dto.setEndDate(null);
        persist(dto);
        return ResponseEntity.ok(dto);
    }

    @PutMapping("/{id}")
    public ResponseEntity<PlantTransferDto> update(@PathVariable String id, @RequestBody PlantTransferDto dto) {
        String cleanId = id.trim();
        PlantTransferDto before = find(cleanId);
        BusinessCenterScope.assertVisible(before);
        // a partial update (for example "Complete") keeps the saved fields
        PlantTransferDto merged = merge(before, dto);
        merged.setId(cleanId);
        if (com.hsb.hris.service.PlantTransferStore.isPermanent(merged.getTransferType())) merged.setEndDate(null);
        persist(merged);
        // a temporary transfer marked Completed: the employee goes back to the original plant
        boolean nowCompleted = before != null && "Active".equalsIgnoreCase(before.getStatus()) && "Completed".equalsIgnoreCase(merged.getStatus());
        if (nowCompleted && !com.hsb.hris.service.PlantTransferStore.isPermanent(merged.getTransferType())) {
            try { store.returnToHomePlant(merged); } catch (Exception ignored) { }
        }
        return ResponseEntity.ok(merged);
    }

    private static PlantTransferDto merge(PlantTransferDto before, PlantTransferDto patch) {
        if (before == null) return patch;
        PlantTransferDto m = new PlantTransferDto();
        m.setEpfNo(patch.getEpfNo() != null ? patch.getEpfNo() : before.getEpfNo());
        m.setEmployeeName(patch.getEmployeeName() != null ? patch.getEmployeeName() : before.getEmployeeName());
        m.setFromPlant(patch.getFromPlant() != null ? patch.getFromPlant() : before.getFromPlant());
        m.setToPlant(patch.getToPlant() != null ? patch.getToPlant() : before.getToPlant());
        m.setTransferDate(patch.getTransferDate() != null ? patch.getTransferDate() : before.getTransferDate());
        m.setEndDate(patch.getEndDate() != null ? patch.getEndDate() : before.getEndDate());
        m.setDaysWorked(patch.getDaysWorked() != null ? patch.getDaysWorked() : before.getDaysWorked());
        m.setProfitCenter(patch.getProfitCenter() != null ? patch.getProfitCenter() : before.getProfitCenter());
        m.setTransferType(patch.getTransferType() != null ? patch.getTransferType() : before.getTransferType());
        m.setStatus(patch.getStatus() != null ? patch.getStatus() : before.getStatus());
        m.setWorkDetails(patch.getWorkDetails() != null ? patch.getWorkDetails() : before.getWorkDetails());
        m.setBusinessCenter(patch.getBusinessCenter() != null ? patch.getBusinessCenter() : before.getBusinessCenter());
        m.setCreatedAt(patch.getCreatedAt() != null ? patch.getCreatedAt() : before.getCreatedAt());
        return m;
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        BusinessCenterScope.assertVisible(find(id.trim()));
        try {
            store.delete(id.trim());
        } catch (Exception ex) {
            // table not reachable: memory only
        }
        transferStore.remove(id.trim());
        return ResponseEntity.noContent().build();
    }
}
