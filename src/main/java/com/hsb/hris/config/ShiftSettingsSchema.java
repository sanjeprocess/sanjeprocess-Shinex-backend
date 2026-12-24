package com.hsb.hris.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Additive, idempotent columns for plant shift settings, for databases that have not run the SQL script. */
@Component
public class ShiftSettingsSchema {

    private static final Logger log = LoggerFactory.getLogger(ShiftSettingsSchema.class);

    private final JdbcTemplate jdbc;

    public ShiftSettingsSchema(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @EventListener(ApplicationReadyEvent.class)
    public void ensureSchema() {
        addColumn("TBL_M_Customer", "Shift_Start", "VARCHAR(5) NULL");
        addColumn("TBL_M_Customer", "Shift_End", "VARCHAR(5) NULL");
        addColumn("TBL_M_Customer", "Min_Work_Hours", "DECIMAL(5,2) NULL");
        addColumn("TBL_M_Customer", "Saturday_Min_Work_Hours", "DECIMAL(5,2) NULL");
        addColumn("TBL_M_Customer", "Count_From_Shift_Start", "BIT NULL");
        addColumn("TBL_M_Customer", "Max_Hours_Cap", "DECIMAL(5,2) NULL");
        addColumn("TBL_T_Attendance", "Min_Work_Hours", "FLOAT NULL");
        addColumn("TBL_T_Attendance", "Day_Off", "NCHAR(1) NULL");
        createAuditTable();
        createPlantTransferTable();
        createApprovalTable();
        addColumn("TBL_Audit_Log", "Login_Name", "NVARCHAR(50) NULL");
        addColumn("TBL_Audit_Log", "User_Role", "NVARCHAR(30) NULL");
        addColumn("TBL_Audit_Log", "Business_Center", "NVARCHAR(100) NULL");
        addColumn("TBL_M_Customer", "Business_Center", "NVARCHAR(100) NULL");
        addColumn("TBL_Emp_Master", "Emp_Code", "NVARCHAR(10) NULL");
        // Last EPF number given in each business center; the next new employee gets this + 1
        addColumn("TBL_M_Company", "Last_EPF_No", "BIGINT NULL");
        fill("UPDATE dbo.TBL_Emp_Master SET Emp_Code = N'91' WHERE NULLIF(LTRIM(RTRIM(Emp_Code)), '') IS NULL");
        addColumn("TBL_T_Addition", "Add_Days", "FLOAT NULL");
        addColumn("TBL_T_Addition", "Day_Off_Dates", "NVARCHAR(200) NULL");
        addColumn("TBL_Emp_Master", "Emp_Active", "BIT NULL");
        fill("UPDATE dbo.TBL_Emp_Master SET Emp_Active = 1 WHERE Emp_Active IS NULL");
        addColumn("TBL_Addition_Master", "Business_Center", "NVARCHAR(100) NULL");
        addColumn("TBL_Dudction_Master", "Business_Center", "NVARCHAR(100) NULL");
        fillEmptyBusinessCenters();
    }

    // Empty plants and sections take the business center most of their employees belong to
    private void fillEmptyBusinessCenters() {
        String[] updates = {
            "UPDATE c SET Business_Center = (SELECT TOP 1 LTRIM(RTRIM(e.Emp_Business_Center)) FROM dbo.TBL_Emp_Master e " +
                "WHERE (LTRIM(RTRIM(e.Emp_Plant_Code)) = LTRIM(RTRIM(c.Cus_Code)) OR LTRIM(RTRIM(e.Emp_Plant_Code)) LIKE LTRIM(RTRIM(c.Cus_Code)) + ' /%') " +
                "AND NULLIF(LTRIM(RTRIM(e.Emp_Business_Center)), '') IS NOT NULL " +
                "GROUP BY LTRIM(RTRIM(e.Emp_Business_Center)) ORDER BY COUNT(*) DESC) " +
                "FROM dbo.TBL_M_Customer c WHERE NULLIF(LTRIM(RTRIM(c.Business_Center)), '') IS NULL",
            "UPDATE s SET Business_Center = (SELECT TOP 1 LTRIM(RTRIM(e.Emp_Business_Center)) FROM dbo.TBL_Emp_Master e " +
                "WHERE LTRIM(RTRIM(e.Emp_Section_Code)) = LTRIM(RTRIM(s.Section_Code)) " +
                "AND NULLIF(LTRIM(RTRIM(e.Emp_Business_Center)), '') IS NOT NULL " +
                "GROUP BY LTRIM(RTRIM(e.Emp_Business_Center)) ORDER BY COUNT(*) DESC) " +
                "FROM dbo.TBL_M_Section s WHERE NULLIF(LTRIM(RTRIM(s.Business_Center)), '') IS NULL"
        };
        for (String sql : updates) {
            try {
                jdbc.execute(sql);
            } catch (Exception ex) {
                log.warn("Filling empty business centers failed: {}", ex.getMessage());
            }
        }
    }

    // Plant transfers (they used to be kept in memory only and were lost on restart)
    // Super Admin approvals for salary changes (statutory holidays, basic salary, addition / deduction types)
    private void createApprovalTable() {
        try {
            jdbc.execute("IF OBJECT_ID(N'dbo.TBL_T_Approval_Request', N'U') IS NULL CREATE TABLE dbo.TBL_T_Approval_Request (" +
                    "Request_ID NVARCHAR(64) NOT NULL PRIMARY KEY, Request_Type NVARCHAR(40) NOT NULL, Entity_Key NVARCHAR(100) NULL, " +
                    "Title NVARCHAR(200) NULL, Details NVARCHAR(1000) NULL, Payload NVARCHAR(MAX) NULL, Requested_By NVARCHAR(50) NULL, " +
                    "Requested_Role NVARCHAR(30) NULL, Business_Center NVARCHAR(100) NULL, Requested_At NVARCHAR(19) NULL, " +
                    "Status NVARCHAR(20) NOT NULL, Decided_By NVARCHAR(50) NULL, Decided_At NVARCHAR(19) NULL, Decision_Note NVARCHAR(500) NULL)");
        } catch (Exception ex) {
            log.warn("Approval table check failed: {}", ex.getMessage());
        }
    }

    private void createPlantTransferTable() {
        try {
            jdbc.execute("IF OBJECT_ID(N'dbo.TBL_T_Plant_Transfer', N'U') IS NULL CREATE TABLE dbo.TBL_T_Plant_Transfer (" +
                    "Transfer_ID NVARCHAR(64) NOT NULL PRIMARY KEY, EPF_No NVARCHAR(20) NULL, Employee_Name NVARCHAR(150) NULL, " +
                    "From_Plant NVARCHAR(200) NULL, To_Plant NVARCHAR(200) NULL, Transfer_Date NVARCHAR(10) NULL, End_Date NVARCHAR(10) NULL, " +
                    "Days_Worked INT NULL, Profit_Center NVARCHAR(100) NULL, Transfer_Type NVARCHAR(40) NULL, Status NVARCHAR(20) NULL, " +
                    "Work_Details NVARCHAR(1000) NULL, Business_Center NVARCHAR(100) NULL, Created_At NVARCHAR(50) NULL)");
        } catch (Exception ex) {
            log.warn("Creating TBL_T_Plant_Transfer failed: {}", ex.getMessage());
        }
    }

    // The system audit trail table, for databases that never had it
    private void createAuditTable() {
        try {
            jdbc.execute("IF OBJECT_ID(N'dbo.TBL_Audit_Log', N'U') IS NULL CREATE TABLE dbo.TBL_Audit_Log (" +
                    "id BIGINT IDENTITY(1,1) NOT NULL PRIMARY KEY, Timestamp DATETIME2 NOT NULL, Performed_By NVARCHAR(100) NULL, " +
                    "Action_Type NVARCHAR(20) NULL, Module_Name NVARCHAR(50) NULL, Entity_ID NVARCHAR(50) NULL, Change_Details NVARCHAR(1000) NULL)");
        } catch (Exception ex) {
            log.warn("Creating TBL_Audit_Log failed: {}", ex.getMessage());
        }
    }

    // Default values for a newly added column
    private void fill(String sql) {
        try {
            jdbc.execute(sql);
        } catch (Exception ex) {
            log.warn("Filling default values failed: {}", ex.getMessage());
        }
    }

    private void addColumn(String table, String column, String definition) {
        try {
            jdbc.execute("IF NOT EXISTS (SELECT 1 FROM sys.columns WHERE object_id = OBJECT_ID(N'dbo." + table + "') AND name = '" + column + "') " +
                    "ALTER TABLE dbo." + table + " ADD " + column + " " + definition);
        } catch (Exception ex) {
            log.warn("Shift settings schema check failed for {}.{}: {}", table, column, ex.getMessage());
        }
    }
}
