package io.finflow.core.domain;

public class CoreSystemUnavailableException extends CoreDomainException {
    public CoreSystemUnavailableException() {
        super("CORE_SYSTEM_UNAVAILABLE", "Core Banking system is temporarily unavailable (chaos mode CORE_DOWN)");
    }
}
