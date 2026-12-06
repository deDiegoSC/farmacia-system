package pe.farmacia.erp.modules.admin;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.SupervisorAuditService;

import java.util.List;
import java.util.Map;

@Service
public class AdminMasterService {

    private static final List<String> ALLOWED_DOC_TYPES = List.of("BOLETA", "FACTURA", "NOTA_CREDITO", "NOTA_VENTA");

    private final JdbcClient jdbc;
    private final PasswordEncoder passwordEncoder;
    private final SupervisorAuditService auditService;

    public AdminMasterService(JdbcClient jdbc, PasswordEncoder passwordEncoder, SupervisorAuditService auditService) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
    }

    // ==================== DATOS DE LA EMPRESA / SEDE ====================

    public Map<String, Object> getBranch(Long branchId) {
        Long bId = branchId != null ? branchId : 1L;
        return jdbc.sql("""
            SELECT id, code, name, TRIM(ruc) AS ruc, address, TRIM(ubigeo) AS ubigeo,
                   phone, TRIM(sunat_establishment_code) AS sunat_establishment_code, is_active
            FROM branches
            WHERE id = :id
            """)
                .param("id", bId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Sede / empresa no encontrada: #" + bId));
    }

    @Transactional
    public Map<String, Object> updateBranch(
            Long branchId,
            String name,
            String ruc,
            String address,
            String ubigeo,
            String phone,
            String sunatEstablishmentCode,
            Long adminId
    ) {
        Long bId = branchId != null ? branchId : 1L;
        Map<String, Object> cur = jdbc.sql("""
            SELECT id, name, TRIM(ruc) AS ruc, address, TRIM(ubigeo) AS ubigeo,
                   phone, TRIM(sunat_establishment_code) AS sunat_establishment_code
            FROM branches
            WHERE id = :id
            FOR UPDATE
            """)
                .param("id", bId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Sede / empresa no encontrada: #" + bId));

        if (name == null || name.isBlank()) {
            throw new BusinessException("El nombre o razón social de la empresa es obligatorio.");
        }
        String cleanName = name.trim().toUpperCase();

        String cleanRuc = ruc != null ? ruc.trim() : "";
        if (!cleanRuc.matches("\\d{11}")) {
            throw new BusinessException("El RUC de la empresa debe tener exactamente 11 dígitos numéricos.");
        }

        String cleanUbigeo = blankToNull(ubigeo);
        if (cleanUbigeo != null && !cleanUbigeo.matches("\\d{6}")) {
            throw new BusinessException("El código de Ubigeo debe tener exactamente 6 dígitos numéricos.");
        }

        String cleanEstCode = blankToNull(sunatEstablishmentCode);
        if (cleanEstCode == null) {
            cleanEstCode = "0000";
        } else if (!cleanEstCode.matches("\\d{4}")) {
            throw new BusinessException("El código de establecimiento SUNAT debe tener exactamente 4 dígitos.");
        }

        String cleanAddress = blankToNull(address);
        String cleanPhone = blankToNull(phone);

        jdbc.sql("""
            UPDATE branches
            SET name = :name,
                ruc = :ruc,
                address = :address,
                ubigeo = :ubigeo,
                phone = :phone,
                sunat_establishment_code = :estCode
            WHERE id = :id
            """)
                .param("name", cleanName)
                .param("ruc", cleanRuc)
                .param("address", cleanAddress)
                .param("ubigeo", cleanUbigeo)
                .param("phone", cleanPhone)
                .param("estCode", cleanEstCode)
                .param("id", bId)
                .update();

        auditService.recordAudit(
                adminId,
                adminId,
                "BRANCH_UPDATED",
                "branches",
                bId,
                Map.of(
                        "name", String.valueOf(cur.get("name")),
                        "ruc", String.valueOf(cur.get("ruc"))
                ),
                Map.of(
                        "name", cleanName,
                        "ruc", cleanRuc,
                        "sunatEstablishmentCode", cleanEstCode
                )
        );

        return Map.of("id", bId, "name", cleanName, "ruc", cleanRuc, "status", "UPDATED");
    }

    // ==================== PROVEEDORES ====================

    public List<Map<String, Object>> listSuppliers() {
        return jdbc.sql("""
            SELECT id, ruc, business_name, contact_name, phone, email, address, payment_terms_days, is_active
            FROM suppliers
            ORDER BY is_active DESC, business_name ASC
            """).query().listOfRows();
    }

    @Transactional
    public Map<String, Object> createSupplier(
            String ruc, String businessName, String contactName,
            String phone, String email, String address,
            Integer paymentTermsDays, Long adminId
    ) {
        String cleanRuc = ruc != null ? ruc.trim() : "";
        if (!cleanRuc.matches("\\d{11}")) {
            throw new BusinessException("El RUC del proveedor debe tener exactamente 11 dígitos numéricos.");
        }
        if (businessName == null || businessName.isBlank()) {
            throw new BusinessException("La razón social del proveedor es obligatoria.");
        }
        int terms = paymentTermsDays != null ? Math.max(0, paymentTermsDays) : 0;

        Long exists = jdbc.sql("SELECT COUNT(*) FROM suppliers WHERE ruc = :ruc")
                .param("ruc", cleanRuc).query(Long.class).single();
        if (exists > 0) {
            throw new BusinessException("Ya existe un proveedor registrado con RUC " + cleanRuc);
        }

        Long id = jdbc.sql("""
            INSERT INTO suppliers (ruc, business_name, contact_name, phone, email, address, payment_terms_days, is_active)
            VALUES (:ruc, :name, :contact, :phone, :email, :addr, :terms, TRUE)
            RETURNING id
            """)
                .param("ruc", cleanRuc)
                .param("name", businessName.trim().toUpperCase())
                .param("contact", blankToNull(contactName))
                .param("phone", blankToNull(phone))
                .param("email", blankToNull(email))
                .param("addr", blankToNull(address))
                .param("terms", terms)
                .query(Long.class)
                .single();

        auditService.recordAudit(adminId, adminId, "SUPPLIER_CREATED", "suppliers", id, null,
                Map.of("ruc", cleanRuc, "businessName", businessName.trim().toUpperCase(), "paymentTermsDays", terms));

        return Map.of("id", id, "status", "CREATED");
    }

    @Transactional
    public Map<String, Object> updateSupplier(
            Long supplierId, String businessName, String contactName,
            String phone, String email, String address,
            Integer paymentTermsDays, Boolean isActive, Long adminId
    ) {
        Map<String, Object> cur = jdbc.sql("SELECT id, business_name, is_active FROM suppliers WHERE id = :id FOR UPDATE")
                .param("id", supplierId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessException("Proveedor no encontrado: #" + supplierId));

        String nextName = (businessName != null && !businessName.isBlank())
                ? businessName.trim().toUpperCase()
                : String.valueOf(cur.get("business_name"));
        boolean nextActive = isActive != null ? isActive : Boolean.TRUE.equals(cur.get("is_active"));
        int terms = paymentTermsDays != null ? Math.max(0, paymentTermsDays) : 0;

        jdbc.sql("""
            UPDATE suppliers
            SET business_name = :name,
                contact_name = :contact,
                phone = :phone,
                email = :email,
                address = :addr,
                payment_terms_days = :terms,
                is_active = :active
            WHERE id = :id
            """)
                .param("name", nextName)
                .param("contact", blankToNull(contactName))
                .param("phone", blankToNull(phone))
                .param("email", blankToNull(email))
                .param("addr", blankToNull(address))
                .param("terms", terms)
                .param("active", nextActive)
                .param("id", supplierId)
                .update();

        auditService.recordAudit(adminId, adminId, "SUPPLIER_UPDATED", "suppliers", supplierId,
                Map.of("businessName", cur.get("business_name"), "isActive", cur.get("is_active")),
                Map.of("businessName", nextName, "isActive", nextActive, "paymentTermsDays", terms));

        return Map.of("id", supplierId, "status", "UPDATED");
    }

    // ==================== CAJAS REGISTRADORAS ====================

    public List<Map<String, Object>> listCashRegisters() {
        return jdbc.sql("""
            SELECT cr.id, cr.branch_id, b.name AS branch_name, cr.code, cr.name, cr.printer_name, cr.is_active
            FROM cash_registers cr
            JOIN branches b ON b.id = cr.branch_id
            ORDER BY cr.branch_id ASC, cr.id ASC
            """).query().listOfRows();
    }

    @Transactional
    public Map<String, Object> createCashRegister(Long branchId, String code, String name, String printerName, Long adminId) {
        Long bId = branchId != null ? branchId : 1L;
        String cleanCode = code != null ? code.trim().toUpperCase() : "";
        if (cleanCode.isBlank() || cleanCode.length() > 10) {
            throw new BusinessException("El código de caja es obligatorio (máximo 10 caracteres).");
        }
        if (name == null || name.isBlank()) {
            throw new BusinessException("El nombre de la caja es obligatorio.");
        }
        Long dup = jdbc.sql("SELECT COUNT(*) FROM cash_registers WHERE branch_id = :b AND code = :c")
                .param("b", bId).param("c", cleanCode).query(Long.class).single();
        if (dup > 0) {
            throw new BusinessException("Ya existe una caja con código " + cleanCode + " en la sede.");
        }

        Long id = jdbc.sql("""
            INSERT INTO cash_registers (branch_id, code, name, printer_name, is_active)
            VALUES (:bId, :code, :name, :printer, TRUE)
            RETURNING id
            """)
                .param("bId", bId)
                .param("code", cleanCode)
                .param("name", name.trim())
                .param("printer", blankToNull(printerName))
                .query(Long.class)
                .single();

        auditService.recordAudit(adminId, adminId, "CASH_REGISTER_CREATED", "cash_registers", id, null,
                Map.of("branchId", bId, "code", cleanCode, "name", name.trim()));
        return Map.of("id", id, "status", "CREATED");
    }

    @Transactional
    public Map<String, Object> updateCashRegister(Long registerId, String name, String printerName, Boolean isActive, Long adminId) {
        Map<String, Object> cur = jdbc.sql("SELECT id, name, is_active FROM cash_registers WHERE id = :id FOR UPDATE")
                .param("id", registerId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessException("Caja registradora no encontrada: #" + registerId));

        String nextName = (name != null && !name.isBlank()) ? name.trim() : String.valueOf(cur.get("name"));
        boolean nextActive = isActive != null ? isActive : Boolean.TRUE.equals(cur.get("is_active"));

        jdbc.sql("UPDATE cash_registers SET name = :name, printer_name = :printer, is_active = :active WHERE id = :id")
                .param("name", nextName)
                .param("printer", blankToNull(printerName))
                .param("active", nextActive)
                .param("id", registerId)
                .update();

        auditService.recordAudit(adminId, adminId, "CASH_REGISTER_UPDATED", "cash_registers", registerId,
                Map.of("name", cur.get("name"), "isActive", cur.get("is_active")),
                Map.of("name", nextName, "isActive", nextActive));
        return Map.of("id", registerId, "status", "UPDATED");
    }

    // ==================== SERIES DE COMPROBANTES ====================

    public List<Map<String, Object>> listDocumentSeries() {
        return jdbc.sql("""
            SELECT ds.id, ds.branch_id, ds.cash_register_id, cr.code AS cash_register_code, cr.name AS cash_register_name,
                   ds.doc_type, TRIM(ds.series) AS series, ds.current_number, ds.is_active
            FROM document_series ds
            LEFT JOIN cash_registers cr ON cr.id = ds.cash_register_id
            ORDER BY ds.doc_type ASC, ds.series ASC
            """).query().listOfRows();
    }

    @Transactional
    public Map<String, Object> createDocumentSeries(
            Long branchId, Long cashRegisterId, String docType, String series, Integer currentNumber, Long adminId
    ) {
        Long bId = branchId != null ? branchId : 1L;
        String dt = docType != null ? docType.trim().toUpperCase() : "";
        if (!ALLOWED_DOC_TYPES.contains(dt)) {
            throw new BusinessException("Tipo de comprobante inválido: " + dt);
        }
        String ser = series != null ? series.trim().toUpperCase() : "";
        if (!ser.matches("[A-Z0-9]{4}")) {
            throw new BusinessException("La serie debe tener exactamente 4 caracteres alfanuméricos (ej. B002, F002).");
        }
        int curNum = currentNumber != null ? Math.max(0, currentNumber) : 0;

        Long dup = jdbc.sql("SELECT COUNT(*) FROM document_series WHERE branch_id = :b AND doc_type = :dt AND TRIM(series) = :s")
                .param("b", bId).param("dt", dt).param("s", ser).query(Long.class).single();
        if (dup > 0) {
            throw new BusinessException("Ya existe la serie " + ser + " para " + dt + " en la sede.");
        }

        Long id = jdbc.sql("""
            INSERT INTO document_series (branch_id, cash_register_id, doc_type, series, current_number, is_active)
            VALUES (:bId, :crId, :dt, :ser, :num, TRUE)
            RETURNING id
            """)
                .param("bId", bId)
                .param("crId", cashRegisterId)
                .param("dt", dt)
                .param("ser", ser)
                .param("num", curNum)
                .query(Long.class)
                .single();

        auditService.recordAudit(adminId, adminId, "DOC_SERIES_CREATED", "document_series", id, null,
                Map.of("docType", dt, "series", ser, "cashRegisterId", cashRegisterId != null ? cashRegisterId : 0, "currentNumber", curNum));
        return Map.of("id", id, "status", "CREATED");
    }

    @Transactional
    public Map<String, Object> updateDocumentSeries(
            Long seriesId, Long cashRegisterId, Integer currentNumber, Boolean isActive, Long adminId
    ) {
        Map<String, Object> cur = jdbc.sql("""
            SELECT id, cash_register_id, doc_type, TRIM(series) AS series, current_number, is_active
            FROM document_series WHERE id = :id FOR UPDATE
            """)
                .param("id", seriesId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessException("Serie no encontrada: #" + seriesId));

        int prevNum = ((Number) cur.get("current_number")).intValue();
        int nextNum = currentNumber != null ? currentNumber : prevNum;
        if (nextNum < prevNum) {
            throw new BusinessException("Por cumplimiento SUNAT no se puede retroceder el correlativo (" + nextNum + " < " + prevNum + ").");
        }
        boolean nextActive = isActive != null ? isActive : Boolean.TRUE.equals(cur.get("is_active"));

        jdbc.sql("""
            UPDATE document_series
            SET cash_register_id = :crId, current_number = :num, is_active = :active
            WHERE id = :id
            """)
                .param("crId", cashRegisterId)
                .param("num", nextNum)
                .param("active", nextActive)
                .param("id", seriesId)
                .update();

        auditService.recordAudit(adminId, adminId, "DOC_SERIES_UPDATED", "document_series", seriesId,
                Map.of("currentNumber", prevNum, "isActive", cur.get("is_active")),
                Map.of("currentNumber", nextNum, "isActive", nextActive, "cashRegisterId", cashRegisterId != null ? cashRegisterId : 0));
        return Map.of("id", seriesId, "status", "UPDATED");
    }

    // ==================== ROLES Y USUARIOS ====================

    public List<Map<String, Object>> listRoles() {
        return jdbc.sql("""
            SELECT r.id, r.code, r.name,
                   (SELECT COUNT(*) FROM role_permissions rp WHERE rp.role_id = r.id) AS permission_count
            FROM roles r
            ORDER BY r.id ASC
            """).query().listOfRows();
    }

    @Transactional
    public Map<String, Object> createUser(
            String username, String fullName, String dni, String email,
            String rawPassword, String rawSupervisorPin, List<String> roleCodes, Long adminId
    ) {
        String cleanUser = username != null ? username.trim().toLowerCase() : "";
        if (!cleanUser.matches("[a-z0-9._-]{3,50}")) {
            throw new BusinessException("Nombre de usuario inválido (3-50 caracteres alfanuméricos, '.', '_' o '-').");
        }
        if (fullName == null || fullName.isBlank()) {
            throw new BusinessException("El nombre completo es obligatorio.");
        }
        if (rawPassword == null || rawPassword.length() < 8) {
            throw new BusinessException("La contraseña inicial debe tener al menos 8 caracteres.");
        }
        if (roleCodes == null || roleCodes.isEmpty()) {
            throw new BusinessException("Debe asignar al menos un rol al usuario.");
        }
        List<String> normalizedRoles = roleCodes.stream()
                .map(c -> c.trim().toUpperCase())
                .distinct()
                .toList();
        if (rawSupervisorPin != null && !rawSupervisorPin.isBlank()
                && !normalizedRoles.contains("ADMIN") && !normalizedRoles.contains("QF")) {
            throw new BusinessException("Solo los usuarios con rol ADMIN o QF pueden tener PIN de supervisor.");
        }

        Long dup = jdbc.sql("SELECT COUNT(*) FROM users WHERE LOWER(username) = :u")
                .param("u", cleanUser).query(Long.class).single();
        if (dup > 0) {
            throw new BusinessException("El usuario '" + cleanUser + "' ya existe.");
        }

        String pwdHash = passwordEncoder.encode(rawPassword);
        String pinHash = (rawSupervisorPin != null && !rawSupervisorPin.isBlank())
                ? passwordEncoder.encode(rawSupervisorPin.trim())
                : null;

        Long userId = jdbc.sql("""
            INSERT INTO users (username, password_hash, supervisor_pin_hash, full_name, dni, email, default_branch_id, is_active)
            VALUES (:u, :pwd, :pin, :name, :dni, :email, 1, TRUE)
            RETURNING id
            """)
                .param("u", cleanUser)
                .param("pwd", pwdHash)
                .param("pin", pinHash)
                .param("name", fullName.trim())
                .param("dni", blankToNull(dni))
                .param("email", blankToNull(email))
                .query(Long.class)
                .single();

        assignRoles(userId, normalizedRoles);

        auditService.recordAudit(adminId, adminId, "USER_CREATED", "users", userId, null,
                Map.of("username", cleanUser, "roles", roleCodes));
        return Map.of("id", userId, "username", cleanUser, "status", "CREATED");
    }

    @Transactional
    public Map<String, Object> updateUser(
            Long targetUserId, String fullName, String dni, String email,
            Boolean isActive, String newPassword, String newSupervisorPin,
            Boolean unlockAccount, List<String> roleCodes, Long adminId
    ) {
        return updateUser(targetUserId, null, fullName, dni, email, isActive, newPassword, newSupervisorPin, unlockAccount, roleCodes, adminId);
    }

    @Transactional
    public Map<String, Object> updateUser(
            Long targetUserId, String username, String fullName, String dni, String email,
            Boolean isActive, String newPassword, String newSupervisorPin,
            Boolean unlockAccount, List<String> roleCodes, Long adminId
    ) {
        Map<String, Object> cur = jdbc.sql("SELECT id, username, full_name, is_active FROM users WHERE id = :id FOR UPDATE")
                .param("id", targetUserId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessException("Usuario no encontrado: #" + targetUserId));

        if (adminId != null && adminId.equals(targetUserId) && Boolean.FALSE.equals(isActive)) {
            throw new BusinessException("No puede desactivar su propia cuenta de administrador activa.");
        }

        String curUsername = String.valueOf(cur.get("username"));
        String nextUsername = curUsername;
        if (username != null && !username.isBlank()) {
            String candidate = username.trim().toLowerCase();
            if (!candidate.matches("^[a-z0-9._-]{3,50}$")) {
                throw new BusinessException("El username debe tener entre 3 y 50 caracteres (letras minúsculas, números, punto, guion o guion bajo).");
            }
            if (!candidate.equalsIgnoreCase(curUsername)) {
                Long dup = jdbc.sql("SELECT COUNT(*) FROM users WHERE LOWER(username) = :u AND id <> :id")
                        .param("u", candidate)
                        .param("id", targetUserId)
                        .query(Long.class)
                        .single();
                if (dup > 0) {
                    throw new BusinessException("El username '" + candidate + "' ya existe.");
                }
            }
            nextUsername = candidate;
        }

        String nextName = (fullName != null && !fullName.isBlank()) ? fullName.trim() : String.valueOf(cur.get("full_name"));
        boolean prevActive = Boolean.TRUE.equals(cur.get("is_active"));
        boolean nextActive = isActive != null ? isActive : prevActive;

        List<String> currentRoles = jdbc.sql("""
            SELECT r.code FROM user_roles ur JOIN roles r ON r.id = ur.role_id WHERE ur.user_id = :id
            """).param("id", targetUserId).query(String.class).list();
        List<String> effectiveRoles = (roleCodes != null && !roleCodes.isEmpty())
                ? roleCodes.stream().map(c -> c.trim().toUpperCase()).distinct().toList()
                : currentRoles;

        if (prevActive && currentRoles.contains("ADMIN") && (!nextActive || !effectiveRoles.contains("ADMIN"))) {
            Long otherActiveAdmins = jdbc.sql("""
                SELECT COUNT(DISTINCT u.id)
                FROM users u
                JOIN user_roles ur ON ur.user_id = u.id
                JOIN roles r ON r.id = ur.role_id
                WHERE u.is_active = TRUE AND r.code = 'ADMIN' AND u.id <> :id
                """).param("id", targetUserId).query(Long.class).single();
            if (otherActiveAdmins == 0L) {
                throw new BusinessException("No puede desactivar ni quitar el rol ADMIN al último administrador activo del sistema.");
            }
        }

        if (newSupervisorPin != null && !newSupervisorPin.isBlank()
                && !effectiveRoles.contains("ADMIN") && !effectiveRoles.contains("QF")) {
            throw new BusinessException("Solo los usuarios con rol ADMIN o QF pueden tener PIN de supervisor.");
        }

        jdbc.sql("""
            UPDATE users
            SET username = :u, full_name = :name, dni = :dni, email = :email, is_active = :active
            WHERE id = :id
            """)
                .param("u", nextUsername)
                .param("name", nextName)
                .param("dni", blankToNull(dni))
                .param("email", blankToNull(email))
                .param("active", nextActive)
                .param("id", targetUserId)
                .update();

        if (newPassword != null && !newPassword.isBlank()) {
            if (newPassword.length() < 8) {
                throw new BusinessException("La nueva contraseña debe tener al menos 8 caracteres.");
            }
            jdbc.sql("UPDATE users SET password_hash = :hash WHERE id = :id")
                    .param("hash", passwordEncoder.encode(newPassword))
                    .param("id", targetUserId)
                    .update();
            jdbc.sql("UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = :id AND revoked_at IS NULL")
                    .param("id", targetUserId)
                    .update();
        }

        if (newSupervisorPin != null && !newSupervisorPin.isBlank()) {
            jdbc.sql("UPDATE users SET supervisor_pin_hash = :hash, pin_failed_attempts = 0, pin_locked_until = NULL WHERE id = :id")
                    .param("hash", passwordEncoder.encode(newSupervisorPin.trim()))
                    .param("id", targetUserId)
                    .update();
        } else if (roleCodes != null && !effectiveRoles.contains("ADMIN") && !effectiveRoles.contains("QF")) {
            jdbc.sql("UPDATE users SET supervisor_pin_hash = NULL, pin_failed_attempts = 0, pin_locked_until = NULL WHERE id = :id")
                    .param("id", targetUserId)
                    .update();
        }

        if (Boolean.TRUE.equals(unlockAccount)) {
            jdbc.sql("""
                UPDATE users
                SET failed_login_attempts = 0, login_locked_until = NULL,
                    pin_failed_attempts = 0, pin_locked_until = NULL
                WHERE id = :id
                """).param("id", targetUserId).update();
        }

        if (!nextActive) {
            jdbc.sql("UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = :id AND revoked_at IS NULL")
                    .param("id", targetUserId).update();
        }

        if (roleCodes != null && !roleCodes.isEmpty()) {
            jdbc.sql("DELETE FROM user_roles WHERE user_id = :id").param("id", targetUserId).update();
            assignRoles(targetUserId, effectiveRoles);
        }

        auditService.recordAudit(adminId, adminId, "USER_UPDATED", "users", targetUserId,
                Map.of("username", curUsername, "fullName", cur.get("full_name"), "isActive", cur.get("is_active")),
                Map.of("username", nextUsername, "fullName", nextName, "isActive", nextActive, "unlocked", Boolean.TRUE.equals(unlockAccount)));

        return Map.of("id", targetUserId, "username", nextUsername, "status", "UPDATED");
    }

    private void assignRoles(Long userId, List<String> roleCodes) {
        for (String code : roleCodes) {
            Long roleId = jdbc.sql("SELECT id FROM roles WHERE code = :code")
                    .param("code", code.trim().toUpperCase())
                    .query(Long.class)
                    .optional()
                    .orElseThrow(() -> new BusinessException("Rol inválido: " + code));
            jdbc.sql("INSERT INTO user_roles (user_id, role_id) VALUES (:uId, :rId) ON CONFLICT DO NOTHING")
                    .param("uId", userId)
                    .param("rId", roleId)
                    .update();
        }
    }

    private static String blankToNull(String val) {
        return (val == null || val.isBlank()) ? null : val.trim();
    }
}
