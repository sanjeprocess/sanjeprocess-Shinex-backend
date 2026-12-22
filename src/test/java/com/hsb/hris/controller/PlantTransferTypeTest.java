package com.hsb.hris.controller;

import com.hsb.hris.controller.transaction.PlantTransferController;
import com.hsb.hris.controller.transaction.PlantTransferController.PlantTransferDto;
import com.hsb.hris.service.PlantTransferStore;
import com.hsb.hris.service.PlantTransferStore.Due;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PlantTransferTypeTest {

    private static PlantTransferDto transfer(String type, String from, String end, String status) {
        PlantTransferDto t = new PlantTransferDto();
        t.setId("tr-1");
        t.setEpfNo("E72");
        t.setFromPlant("130013 (RIDIGAMA)");
        t.setToPlant("130017 (KATUNAYAKA)");
        t.setTransferType(type);
        t.setTransferDate(from);
        t.setEndDate(end);
        t.setStatus(status);
        return t;
    }

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 22);

    @Test
    void temporaryEndsAfterTheEndDateAndReturnsHome() {
        assertEquals(Due.NONE, PlantTransferStore.dueAction(transfer("Temporary", "2026-12-01", "2026-12-22", "Active"), TODAY));   // last day: still on
        assertEquals(Due.COMPLETE_AND_RETURN, PlantTransferStore.dueAction(transfer("Temporary", "2026-12-01", "2026-12-21", "Active"), TODAY));
        assertEquals(Due.NONE, PlantTransferStore.dueAction(transfer("Temporary", "2026-12-01", "2026-12-21", "Completed"), TODAY));
        // old type names count as temporary
        assertEquals(Due.COMPLETE_AND_RETURN, PlantTransferStore.dueAction(transfer("Temporary Support", "2026-12-01", "2026-12-10", "Active"), TODAY));
        assertEquals(Due.COMPLETE_AND_RETURN, PlantTransferStore.dueAction(transfer("Special Project", "2026-12-01", "2026-12-10", "Active"), TODAY));
        // no end date: stays active
        assertEquals(Due.NONE, PlantTransferStore.dueAction(transfer("Temporary", "2026-12-01", null, "Active"), TODAY));
    }

    @Test
    void permanentAppliesFromItsTransferDate() {
        assertEquals(Due.APPLY_PERMANENT, PlantTransferStore.dueAction(transfer("Permanent", "2026-12-22", null, "Active"), TODAY));
        assertEquals(Due.APPLY_PERMANENT, PlantTransferStore.dueAction(transfer("Permanent Transfer", "2026-11-01", null, "Active"), TODAY));
        assertEquals(Due.NONE, PlantTransferStore.dueAction(transfer("Permanent", "2026-12-23", null, "Active"), TODAY));   // future
    }

    @Test
    void plantCodeFromTheShownText() {
        assertEquals("130013", PlantTransferStore.plantCode("130013 (RIDIGAMA)"));
        assertEquals("130013", PlantTransferStore.plantCode("130013 - RIDIGAMA"));
        assertEquals("130013", PlantTransferStore.plantCode("130013"));
        assertEquals("", PlantTransferStore.plantCode(null));
    }

    @Test
    void completingATemporaryTransferReturnsTheEmployeeHome() {
        PlantTransferStore store = mock(PlantTransferStore.class);
        PlantTransferDto saved = transfer("Temporary", "2026-12-01", "2026-12-31", "Active");
        when(store.get("tr-1")).thenReturn(Optional.of(saved));
        PlantTransferController controller = new PlantTransferController(store);

        PlantTransferDto patch = new PlantTransferDto();   // the "Complete" button sends only these
        patch.setStatus("Completed");
        patch.setEndDate("2026-12-22");
        PlantTransferDto result = controller.update("tr-1", patch).getBody();

        assertEquals("E72", result.getEpfNo());                   // saved fields kept
        assertEquals("130017 (KATUNAYAKA)", result.getToPlant());
        assertEquals("Completed", result.getStatus());
        verify(store).save(any());
        verify(store).returnToHomePlant(result);
    }

    @Test
    void completingAPermanentTransferDoesNotReturnHome() {
        PlantTransferStore store = mock(PlantTransferStore.class);
        when(store.get("tr-1")).thenReturn(Optional.of(transfer("Permanent", "2026-12-01", null, "Active")));
        PlantTransferController controller = new PlantTransferController(store);
        PlantTransferDto patch = new PlantTransferDto();
        patch.setStatus("Completed");
        controller.update("tr-1", patch);
        verify(store, never()).returnToHomePlant(any());
    }

    @Test
    void permanentTransferIsSavedWithoutEndDate() {
        PlantTransferStore store = mock(PlantTransferStore.class);
        PlantTransferController controller = new PlantTransferController(store);
        PlantTransferDto t = transfer("Permanent", "2026-12-01", "2026-12-31", "Active");
        assertNull(controller.create(t).getBody().getEndDate());
    }
}
