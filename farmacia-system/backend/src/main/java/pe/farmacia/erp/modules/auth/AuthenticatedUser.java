package pe.farmacia.erp.modules.auth;

import java.util.List;

public record AuthenticatedUser(
        Long id,
        String username,
        String fullName,
        String dni,
        Long branchId,
        List<String> roles,
        List<String> permissions
) {}
