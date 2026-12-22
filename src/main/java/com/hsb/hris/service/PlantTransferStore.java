package com.hsb.hris.service;

import com.hsb.hris.controller.transaction.PlantTransferController.PlantTransferDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Plant transfers saved in TBL_T_Plant_Transfer (they used to live only in memory and were lost on restart).
 * Transfer type rules:
 *  - Temporary: Transfer Date + End Date. After the End Date the transfer becomes "Completed" and the
 *    employee's plant goes back to the original (From) plant.
 *  - Permanent: no End Date. From the Transfer Date the new (To) plant is the employee's plant.
 */
@Service
public class PlantTransferStore {

    private static final Logger log = LoggerFactory.getLogger(PlantTransferStore.class);
    private static final String COLS = "Transfer_ID, EPF_No, Employee_Name, From_Plant, To_Plant, Transfer_Date, End_Date, Days_Worked, " +
            "Profit_Center, Transfer_Type, Status, Work_Details, Business_Center, Created_At";

    private final JdbcTemplate jdbc;

    public PlantTransferStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------- rules (pure, unit tested)

    public static boolean isPermanent(String transferType) {
        return transferType != null && transferType.toLowerCase().contains("perm");
    }

    /** "130013 (RIDIGAMA)" / "130013 - RIDIGAMA" / "130013" -> "130013" */
    public static String plantCode(String value) {
        if (value == null) return "";
        String v = value.trim();
        int cut = v.length();
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == ' ' || c == '(' || c == '/' || c == '-') { cut = i; break; }
        }
        return v.substring(0, cut).trim();
    }

    public enum Due { NONE, COMPLETE_AND_RETURN, APPLY_PERMANENT }

    /** What must happen to an Active transfer on the given day. */
    public static Due dueAction(PlantTransferDto t, LocalDate today) {
        if (t == null || !"Active".equalsIgnoreCase(t.getStatus())) return Due.NONE;
        String day = today.toString();
        if (isPermanent(t.getTransferType())) {
            return t.getTransferDate() != null && !t.getTransferDate().isBlank() && t.getTransferDate().compareTo(day) <= 0
                    ? Due.APPLY_PERMANENT : Due.NONE;
        }
        String end = t.getEndDate();
        return end != null && !end.isBlank() && end.compareTo(day) < 0 ? Due.COMPLETE_AND_RETURN : Due.NONE;
    }

    // ---------- storage

    public List<PlantTransferDto> list() {
        return jdbc.query("SELECT " + COLS + " FROM dbo.TBL_T_Plant_Transfer", (rs, n) -> {
            PlantTransferDto d = new PlantTransferDto();
            d.setId(rs.getString(1));
            d.setEpfNo(rs.getString(2));
            d.setEmployeeName(rs.getString(3));
            d.setFromPlant(rs.getString(4));
            d.setToPlant(rs.getString(5));
            d.setTransferDate(rs.getString(6));
            d.setEndDate(rs.getString(7));
            int days = rs.getInt(8);
            d.setDaysWorked(rs.wasNull() ? null : days);
            d.setProfitCenter(rs.getString(9));
            d.setTransferType(rs.getString(10));
            d.setStatus(rs.getString(11));
            d.setWorkDetails(rs.getString(12));
            d.setBusinessCenter(rs.getString(13));
            d.setCreatedAt(rs.getString(14));
            return d;
        });
    }

    public Optional<PlantTransferDto> get(String id) {
        return list().stream().filter(t -> t.getId() != null && t.getId().trim().equals(id.trim())).findFirst();
    }

    public void save(PlantTransferDto d) {
        int updated = jdbc.update("UPDATE dbo.TBL_T_Plant_Transfer SET EPF_No = ?, Employee_Name = ?, From_Plant = ?, To_Plant = ?, " +
                        "Transfer_Date = ?, End_Date = ?, Days_Worked = ?, Profit_Center = ?, Transfer_Type = ?, Status = ?, " +
                        "Work_Details = ?, Business_Center = ?, Created_At = ? WHERE Transfer_ID = ?",
                d.getEpfNo(), d.getEmployeeName(), d.getFromPlant(), d.getToPlant(), d.getTransferDate(), blankToNull(d.getEndDate()),
                d.getDaysWorked(), d.getProfitCenter(), d.getTransferType(), d.getStatus(), d.getWorkDetails(), d.getBusinessCenter(),
                d.getCreatedAt(), d.getId());
        if (updated == 0) {
            jdbc.update("INSERT INTO dbo.TBL_T_Plant_Transfer (" + COLS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    d.getId(), d.getEpfNo(), d.getEmployeeName(), d.getFromPlant(), d.getToPlant(), d.getTransferDate(),
                    blankToNull(d.getEndDate()), d.getDaysWorked(), d.getProfitCenter(), d.getTransferType(), d.getStatus(),
                    d.getWorkDetails(), d.getBusinessCenter(), d.getCreatedAt());
        }
    }

    public void delete(String id) {
        jdbc.update("DELETE FROM dbo.TBL_T_Plant_Transfer WHERE Transfer_ID = ?", id);
    }

    // ---------- employee plant changes

    /** A finished temporary transfer: the employee goes back to the From plant (only while still on the To plant). */
    public void returnToHomePlant(PlantTransferDto t) {
        String from = plantCode(t.getFromPlant());
        String to = plantCode(t.getToPlant());
        if (from.isEmpty() || t.getEpfNo() == null) return;
        try {
            jdbc.update("UPDATE dbo.TBL_Emp_Master SET Emp_Plant_Code = ? WHERE LTRIM(RTRIM(Emp_EPF_No)) = ? " +
                            "AND (NULLIF(LTRIM(RTRIM(Emp_Plant_Code)), '') IS NULL OR LTRIM(RTRIM(Emp_Plant_Code)) = ?) " +
                            "AND EXISTS (SELECT 1 FROM dbo.TBL_M_Customer WHERE LTRIM(RTRIM(Cus_Code)) = ?)",
                    from, t.getEpfNo().trim(), to, from);
        } catch (Exception ex) {
            log.warn("Plant of {} could not be set back to {}: {}", t.getEpfNo(), from, ex.getMessage());
        }
    }

    /** A permanent transfer: the To plant becomes the employee's plant. */
    public void applyPermanentPlant(PlantTransferDto t) {
        String to = plantCode(t.getToPlant());
        if (to.isEmpty() || t.getEpfNo() == null) return;
        try {
            jdbc.update("UPDATE dbo.TBL_Emp_Master SET Emp_Plant_Code = ? WHERE LTRIM(RTRIM(Emp_EPF_No)) = ? " +
                            "AND EXISTS (SELECT 1 FROM dbo.TBL_M_Customer WHERE LTRIM(RTRIM(Cus_Code)) = ?)",
                    to, t.getEpfNo().trim(), to);
        } catch (Exception ex) {
            log.warn("Plant of {} could not be set to {}: {}", t.getEpfNo(), to, ex.getMessage());
        }
    }

    /** Runs the date rules for every Active transfer: finished temporary ones return, due permanent ones apply. */
    public void applyDueChanges(LocalDate today) {
        try {
            for (PlantTransferDto t : list()) {
                Due due = dueAction(t, today);
                if (due == Due.COMPLETE_AND_RETURN) {
                    t.setStatus("Completed");
                    save(t);
                    returnToHomePlant(t);
                } else if (due == Due.APPLY_PERMANENT) {
                    t.setStatus("Completed");
                    save(t);
                    applyPermanentPlant(t);
                }
            }
        } catch (Exception ex) {
            log.warn("Plant transfer date rules could not run: {}", ex.getMessage());
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
