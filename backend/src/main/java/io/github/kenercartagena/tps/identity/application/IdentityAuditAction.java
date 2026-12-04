package io.github.kenercartagena.tps.identity.application;

import io.github.kenercartagena.tps.shared.audit.AuditAction;

/**
 * Security events of the identity module, kept in the audit trail. Part of what auditors
 * filter on: never rename them.
 */
public enum IdentityAuditAction implements AuditAction {

    /** A user logged in. */
    LOGIN_SUCCEEDED(Resource.USER),
    /** A login was refused; the user, if the username exists, and the reason are recorded. */
    LOGIN_FAILED(Resource.USER),
    /** Too many failed logins: the user is locked for a while. */
    USER_LOCKED(Resource.USER),
    /** An authenticated user called an operation their role does not allow (403). */
    ACCESS_DENIED(Resource.REQUEST),
    USER_CREATED(Resource.USER),
    USER_ROLE_CHANGED(Resource.USER),
    USER_STATUS_CHANGED(Resource.USER),
    /** A user changed their own password (the password itself is never recorded). */
    PASSWORD_CHANGED(Resource.USER);

    private final String resourceType;

    IdentityAuditAction(String resourceType) {
        this.resourceType = resourceType;
    }

    @Override
    public String code() {
        return name();
    }

    @Override
    public String resourceType() {
        return resourceType;
    }

    private static final class Resource {
        static final String USER = "USER";
        static final String REQUEST = "REQUEST";
    }
}
