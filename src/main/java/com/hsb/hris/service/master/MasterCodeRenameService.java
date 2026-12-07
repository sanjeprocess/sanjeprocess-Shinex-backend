package com.hsb.hris.service.master;

import com.hsb.hris.entity.AdditionMaster;
import com.hsb.hris.entity.DeductionMaster;
import com.hsb.hris.repository.AdditionMasterRepository;
import com.hsb.hris.repository.DeductionMasterRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Changes the code of an Addition Type or Deduction Type after it is saved. The type is saved under the new code,
 * every transaction that used the old code is moved to the new code, and the old code is removed - all in one
 * database transaction, so either everything changes or nothing does.
 */
@Service
public class MasterCodeRenameService {

    private final AdditionMasterRepository additions;
    private final DeductionMasterRepository deductions;
    private final JdbcTemplate jdbc;

    public MasterCodeRenameService(AdditionMasterRepository additions, DeductionMasterRepository deductions, JdbcTemplate jdbc) {
        this.additions = additions;
        this.deductions = deductions;
        this.jdbc = jdbc;
    }

    @Transactional
    public AdditionMaster renameAddition(String oldCode, AdditionMaster edited) {
        String newCode = edited.getAdditionCode().trim();
        if (additions.findById(newCode).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Addition code " + newCode + " already exists");
        }
        AdditionMaster old = additions.findById(oldCode)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Addition code " + oldCode + " not found"));
        edited.setAdditionCode(newCode);
        AdditionMaster saved = additions.saveAndFlush(edited);
        jdbc.update("UPDATE dbo.TBL_T_Addition SET Add_Code = ? WHERE LTRIM(RTRIM(Add_Code)) = ?", newCode, oldCode.trim());
        additions.delete(old);
        additions.flush();
        return saved;
    }

    @Transactional
    public DeductionMaster renameDeduction(String oldCode, DeductionMaster edited) {
        String newCode = edited.getDudCode().trim();
        if (deductions.findById(newCode).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Deduction code " + newCode + " already exists");
        }
        DeductionMaster old = deductions.findById(oldCode)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Deduction code " + oldCode + " not found"));
        edited.setDudCode(newCode);
        DeductionMaster saved = deductions.saveAndFlush(edited);
        jdbc.update("UPDATE dbo.TBL_T_Diduction SET Did_Code = ? WHERE LTRIM(RTRIM(Did_Code)) = ?", newCode, oldCode.trim());
        jdbc.update("UPDATE dbo.TBL_Deduction_Transaction SET Did_Code = ? WHERE LTRIM(RTRIM(Did_Code)) = ?", newCode, oldCode.trim());
        deductions.delete(old);
        deductions.flush();
        return saved;
    }
}
