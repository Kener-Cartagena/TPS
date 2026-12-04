package io.github.kenercartagena.tps.shared.audit;

/**
 * Something that can happen to a resource and is worth auditing, e.g. {@code USER_CREATED}
 * on a {@code USER}. Each module defines its own actions, typically as an enum:
 *
 * <pre>{@code
 * enum IdentityAuditAction implements AuditAction {
 *     USER_CREATED("USER");
 *     ...
 *     public String code() { return name(); }
 * }
 * }</pre>
 *
 * <p>Codes and resource types are stored and filtered on: once released, never rename
 * them. Use {@code UPPER_SNAKE_CASE}.
 */
public interface AuditAction {

    /** What happened, e.g. {@code USER_CREATED}. */
    String code();

    /** The kind of resource it happened to, e.g. {@code USER}. */
    String resourceType();
}
