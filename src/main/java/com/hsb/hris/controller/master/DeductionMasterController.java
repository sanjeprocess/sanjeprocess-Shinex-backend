package com.hsb.hris.controller.master;

import com.hsb.hris.entity.DeductionMaster;
import com.hsb.hris.repository.DeductionMasterRepository;
import com.hsb.hris.security.BusinessCenterScope;
import com.hsb.hris.service.ApprovalService;
import com.hsb.hris.service.master.MasterCodeRenameService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping({"/api/deduction-types", "/api/master/deductions"})
public class DeductionMasterController extends GenericMasterController<DeductionMaster, String> {

    private final MasterCodeRenameService renamer;

    public DeductionMasterController(DeductionMasterRepository repo, MasterCodeRenameService renamer) {
        super(repo);
        this.renamer = renamer;
    }

    private static final Map<String, String> LABELS = labels("dudCode", "Code", "dudName", "Name", "dudAmount", "Amount", "ifLoan", "Is Loan", "ifUniform", "Uniform", "other", "Other");

    private static Map<String, String> labels(String... pairs) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
        return m;
    }

    private static String describe(DeductionMaster e) {
        String c = e == null || e.getDudCode() == null ? "" : e.getDudCode().trim();
        String n = e == null || e.getDudName() == null ? "" : e.getDudName().trim();
        return "Deduction type " + c + (n.isEmpty() ? "" : " (" + n + ")");
    }

    /** A new type by anyone but a Super Admin waits for approval. */
    @Override
    @PostMapping
    public DeductionMaster create(@RequestBody DeductionMaster entity) {
        if (ApprovalService.needsApproval() && entity != null) {
            Map<String, Object> payload = new HashMap<>();
            payload.put("id", "");
            payload.put("entity", entity);
            ApprovalService.get().submitAndStop(ApprovalService.DEDUCTION_TYPE_SAVE, entity.getDudCode() == null ? "" : entity.getDudCode().trim(),
                    describe(entity) + " - add", ApprovalService.changes(null, entity, LABELS), payload, entity.getBusinessCenter(), entity);
        }
        return super.create(entity);
    }

    /** Removing a type by anyone but a Super Admin waits for approval. */
    @Override
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        Optional<DeductionMaster> existing = repo.findById(id == null ? "" : id.trim());
        if (ApprovalService.needsApproval() && existing.isPresent()) {
            BusinessCenterScope.assertWritable(existing.get());
            ApprovalService.get().submitAndStop(ApprovalService.DEDUCTION_TYPE_DELETE, id.trim(), describe(existing.get()) + " - remove",
                    "Remove this type", Map.of("id", id.trim()), existing.get().getBusinessCenter(), null);
        }
        return super.delete(id);
    }

    /** An edit with a new code renames the type and moves its transactions to the new code. */
    @Override
    @PutMapping("/{id}")
    public ResponseEntity<DeductionMaster> update(@PathVariable String id, @RequestBody DeductionMaster entity) {
        Optional<DeductionMaster> existing = repo.findById(id);
        if (ApprovalService.needsApproval() && existing.isPresent() && entity != null) {
            BusinessCenterScope.assertWritable(existing.get());
            Map<String, Object> payload = new HashMap<>();
            payload.put("id", id);
            payload.put("entity", entity);
            ApprovalService.get().submitAndStop(ApprovalService.DEDUCTION_TYPE_SAVE, id.trim(), describe(existing.get()) + " - change",
                    ApprovalService.changes(existing.get(), entity, LABELS), payload, existing.get().getBusinessCenter(), entity);
        }
        if (existing.isEmpty() || entity == null) return super.update(id, entity);
        String savedCode = existing.get().getDudCode();
        String newCode = entity.getDudCode() == null ? "" : entity.getDudCode().trim();
        if (newCode.isEmpty() || newCode.equalsIgnoreCase(savedCode.trim())) {
            entity.setDudCode(savedCode);
            return super.update(id, entity);
        }
        BusinessCenterScope.assertWritable(existing.get());
        return ResponseEntity.ok(renamer.renameDeduction(savedCode, entity));
    }
}
