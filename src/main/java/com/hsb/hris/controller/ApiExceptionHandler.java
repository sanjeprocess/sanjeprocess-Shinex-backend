package com.hsb.hris.controller;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<String> handleDataIntegrityViolation(DataIntegrityViolationException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body("Cannot delete record because it is referenced by active employee or transaction data.");
    }

    /** A change that waits for Super Admin approval: 202 Accepted. */
    @ExceptionHandler(com.hsb.hris.service.ApprovalService.PendingApprovalException.class)
    public ResponseEntity<java.util.Map<String, Object>> handlePendingApproval(com.hsb.hris.service.ApprovalService.PendingApprovalException ex) {
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("pendingApproval", true);
        body.put("requestId", ex.getRequestId());
        body.put("message", ex.getMessage());
        body.put("data", ex.getData());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(body);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<String> handleIllegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ex.getMessage());
    }
}
