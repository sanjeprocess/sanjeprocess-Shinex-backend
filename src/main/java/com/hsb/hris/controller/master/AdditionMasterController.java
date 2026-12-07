package com.hsb.hris.controller.master;

import com.hsb.hris.entity.AdditionMaster;
import com.hsb.hris.repository.AdditionMasterRepository;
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
@RequestMapping({"/api/addition-types", "/api/master/additions"})
public class AdditionMasterController extends GenericMasterController<AdditionMaster, String> {

    private final MasterCodeRenameService renamer;

    public AdditionMasterController(AdditionMasterRepository repo, MasterCodeRenameService renamer) {
        super(repo);
        this.renamer = renamer;
    }

    /** An edit with a new code renames the type and moves its transactions to the new code. */
    @Override
    @PutMapping("/{id}")
    public ResponseEntity<AdditionMaster> update(@PathVariable String id, @RequestBody AdditionMaster entity) {
        Optional<AdditionMaster> existing = repo.findById(id);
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
