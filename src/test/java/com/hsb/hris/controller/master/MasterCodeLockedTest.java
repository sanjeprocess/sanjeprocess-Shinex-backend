package com.hsb.hris.controller.master;

import com.hsb.hris.entity.AdditionMaster;
import com.hsb.hris.entity.DeductionMaster;
import com.hsb.hris.repository.AdditionMasterRepository;
import com.hsb.hris.repository.DeductionMasterRepository;
import com.hsb.hris.service.master.MasterCodeRenameService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Addition and Deduction Type codes can be changed after they are saved; their transactions move with them. */
class MasterCodeLockedTest {

    private final AdditionMasterRepository additions = mock(AdditionMasterRepository.class);
    private final DeductionMasterRepository deductions = mock(DeductionMasterRepository.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final MasterCodeRenameService renamer = new MasterCodeRenameService(additions, deductions, jdbc);

    private static AdditionMaster addition(String code, String name) {
        AdditionMaster a = new AdditionMaster();
        a.setAdditionCode(code);
        a.setAdditionName(name);
        return a;
    }

    @Test
    void sameCodeIsAPlainEdit() {
        AdditionMaster saved = addition("BA", "Basic Add");
        when(additions.findById("BA")).thenReturn(Optional.of(saved));
        when(additions.save(any(AdditionMaster.class))).thenAnswer(i -> i.getArgument(0));

        new AdditionMasterController(additions, renamer).update("BA", addition("BA", "Basic Addition"));

        ArgumentCaptor<AdditionMaster> written = ArgumentCaptor.forClass(AdditionMaster.class);
        verify(additions).save(written.capture());
        assertEquals("BA", written.getValue().getAdditionCode());
        assertEquals("Basic Addition", written.getValue().getAdditionName());
        verifyNoInteractions(jdbc);
    }

    @Test
    void newAdditionCodeRenamesAndMovesTransactions() {
        AdditionMaster saved = addition("BA", "Basic Add");
        when(additions.findById("BA")).thenReturn(Optional.of(saved));
        when(additions.findById("BA2")).thenReturn(Optional.empty());
        when(additions.saveAndFlush(any(AdditionMaster.class))).thenAnswer(i -> i.getArgument(0));

        AdditionMaster result = new AdditionMasterController(additions, renamer).update("BA", addition(" BA2 ", "Basic Add")).getBody();

        assertEquals("BA2", result.getAdditionCode());
        // new code saved first, then the transactions moved, then the old code removed (the database link needs this order)
        InOrder order = inOrder(additions, jdbc);
        order.verify(additions).saveAndFlush(argThat(a -> "BA2".equals(a.getAdditionCode())));
        order.verify(jdbc).update(contains("UPDATE dbo.TBL_T_Addition SET Add_Code"), eq("BA2"), eq("BA"));
        order.verify(additions).delete(saved);
    }

    @Test
    void newCodeThatAlreadyExistsIsRefused() {
        when(additions.findById("BA")).thenReturn(Optional.of(addition("BA", "Basic Add")));
        when(additions.findById("OT")).thenReturn(Optional.of(addition("OT", "Other")));

        assertThrows(ResponseStatusException.class,
                () -> new AdditionMasterController(additions, renamer).update("BA", addition("OT", "Basic Add")));
        verify(additions, never()).saveAndFlush(any());
        verifyNoInteractions(jdbc);
    }

    @Test
    void newDeductionCodeMovesMonthlyDeductionsAndTransactions() {
        DeductionMaster saved = new DeductionMaster();
        saved.setDudCode("UNI");
        when(deductions.findById("UNI")).thenReturn(Optional.of(saved));
        when(deductions.findById("UNIF")).thenReturn(Optional.empty());
        when(deductions.saveAndFlush(any(DeductionMaster.class))).thenAnswer(i -> i.getArgument(0));

        DeductionMaster edit = new DeductionMaster();
        edit.setDudCode("UNIF");
        new DeductionMasterController(deductions, renamer).update("UNI", edit);

        verify(jdbc).update(contains("UPDATE dbo.TBL_T_Diduction SET Did_Code"), eq("UNIF"), eq("UNI"));
        verify(jdbc).update(contains("UPDATE dbo.TBL_Deduction_Transaction SET Did_Code"), eq("UNIF"), eq("UNI"));
        verify(deductions).delete(saved);
    }
}
