package io.finflow.core.domain;

public class CoreExternalRefConflictException extends CoreDomainException {
    public CoreExternalRefConflictException(String externalRef) {
        super("CORE_EXTERNAL_REF_CONFLICT", "External reference already exists with different transfer details: " + externalRef);
    }
}
