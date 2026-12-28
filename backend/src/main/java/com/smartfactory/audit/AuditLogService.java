/*
 * Responsibility: pages through the audit log.
 */
package com.smartfactory.audit;

import org.springframework.stereotype.Service;

import com.smartfactory.common.Page;
import com.smartfactory.common.PageRequest;

@Service
public class AuditLogService {

    private final AuditLog auditLog;

    public AuditLogService(AuditLog auditLog) {
        this.auditLog = auditLog;
    }

    public Page<AuditLog.Entry> page(PageRequest request) {
        return Page.of(auditLog.page(request.size(), request.offset()), request, auditLog.count());
    }
}
