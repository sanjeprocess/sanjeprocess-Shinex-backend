package com.hsb.hris.controller.master;

import com.hsb.hris.entity.DeductionMaster;
import com.hsb.hris.repository.DeductionMasterRepository;
import com.hsb.hris.security.BusinessCenterScope;
import com.hsb.hris.service.master.MasterCodeRenameService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

@RestController
@RequestMapping({"/api/deduction-types", "/api/master/deductions"})
public class DeductionMasterController extends GenericMasterController<DeductionMaster, String> {

    private final MasterCodeRenameService renamer;

    public DeductionMasterController(DeductionMasterRepository repo, MasterCodeRenameService renamer) {
        super(repo);
        this.renamer = renamer;
    }

    /** An edit with a new code renames the type and moves its transactions to the new code. */
    @Override
    @PutMapping("/{id}")
    public ResponseEntity<DeductionMaster> update(@PathVariable String id, @RequestBody DeductionMaster entity) {
        Optional<DeductionMaster> existing = repo.findById(id);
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
