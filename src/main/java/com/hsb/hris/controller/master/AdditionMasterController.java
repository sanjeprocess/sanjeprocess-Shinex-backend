package com.hsb.hris.controller.master;

import com.hsb.hris.entity.AdditionMaster;
import com.hsb.hris.repository.AdditionMasterRepository;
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
@RequestMapping({"/api/addition-types", "/api/master/additions"})
public class AdditionMasterController extends GenericMasterController<AdditionMaster, String> {

    private final MasterCodeRenameService renamer;

    public AdditionMasterController(AdditionMasterRepository repo, MasterCodeRenameService renamer) {
        super(repo);
        this.renamer = renamer;
    }

    private static final Map<String, String> LABELS = labels("additionCode", "Code", "additionName", "Name", "additionValue", "Value", "addToEpf", "Add to EPF", "addToBasic", "Add to Basic", "addOther", "Other");

    private static Map<String, String> labels(String... pairs) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
        return m;
    }

    private static String describe(AdditionMaster e) {
        String c = e == null || e.getAdditionCode() == null ? "" : e.getAdditionCode().trim();
        String n = e == null || e.getAdditionName() == null ? "" : e.getAdditionName().trim();
        return "Addition type " + c + (n.isEmpty() ? "" : " (" + n + ")");
    }

    /** A new type by anyone but a Super Admin waits for approval. */
    @Override
    @PostMapping
    public AdditionMaster create(@RequestBody AdditionMaster entity) {
        if (ApprovalService.needsApproval() && entity != null) {
            Map<String, Object> payload = new HashMap<>();
            payload.put("id", "");
            payload.put("entity", entity);
            ApprovalService.get().submitAndStop(ApprovalService.ADDITION_TYPE_SAVE, entity.getAdditionCode() == null ? "" : entity.getAdditionCode().trim(),
                    describe(entity) + " - add", ApprovalService.changes(null, entity, LABELS), payload, entity.getBusinessCenter(), entity);
        }
        return super.create(entity);
    }

    /** Removing a type by anyone but a Super Admin waits for approval. */
    @Override
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        Optional<AdditionMaster> existing = repo.findById(id == null ? "" : id.trim());
        if (ApprovalService.needsApproval() && existing.isPresent()) {
            BusinessCenterScope.assertWritable(existing.get());
            ApprovalService.get().submitAndStop(ApprovalService.ADDITION_TYPE_DELETE, id.trim(), describe(existing.get()) + " - remove",
                    "Remove this type", Map.of("id", id.trim()), existing.get().getBusinessCenter(), null);
        }
        return super.delete(id);
    }

    /** An edit with a new code renames the type and moves its transactions to the new code. */
    @Override
    @PutMapping("/{id}")
    public ResponseEntity<AdditionMaster> update(@PathVariable String id, @RequestBody AdditionMaster entity) {
        Optional<AdditionMaster> existing = repo.findById(id);
        if (ApprovalService.needsApproval() && existing.isPresent() && entity != null) {
            BusinessCenterScope.assertWritable(existing.get());
            Map<String, Object> payload = new HashMap<>();
            payload.put("id", id);
            payload.put("entity", entity);
            ApprovalService.get().submitAndStop(ApprovalService.ADDITION_TYPE_SAVE, id.trim(), describe(existing.get()) + " - change",
                    ApprovalService.changes(existing.get(), entity, LABELS), payload, existing.get().getBusinessCenter(), entity);
        }
        if (existing.isEmpty() || entity == null) return super.update(id, entity);
        String savedCode = existing.get().getAdditionCode();
        String newCode = entity.getAdditionCode() == null ? "" : entity.getAdditionCode().trim();
        if (newCode.isEmpty() || newCode.equalsIgnoreCase(savedCode.trim())) {
            entity.setAdditionCode(savedCode);
            return super.update(id, entity);
        }
        BusinessCenterScope.assertWritable(existing.get());
        return ResponseEntity.ok(renamer.renameAddition(savedCode, entity));
    }
}
