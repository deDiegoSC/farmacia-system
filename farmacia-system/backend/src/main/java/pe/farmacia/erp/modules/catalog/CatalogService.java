package pe.farmacia.erp.modules.catalog;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.MoneyAndTaxCalculator;
import pe.farmacia.erp.common.SupervisorAuditService;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class CatalogService {

    private final JdbcClient jdbc;
    private final SupervisorAuditService auditService;

    public CatalogService(JdbcClient jdbc, SupervisorAuditService auditService) {
        this.jdbc = jdbc;
        this.auditService = auditService;
    }

    public record PresentationDto(
            Long id,
            Long unitId,
            String unitCode,
            String unitName,
            Integer factorBase,
            BigDecimal priceInclIgv,
            Boolean isDefaultSale,
            String barcode
    ) {}

    public record LotSummaryDto(
            Long lotId,
            String lotCode,
            LocalDate expirationDate,
            Integer stockBase,
            Long daysToExpire,
            String semaphore
    ) {}

    public record ProductSearchDto(
            Long id,
            String sku,
            String name,
            Long laboratoryId,
            String laboratoryName,
            Long therapeuticActionId,
            String therapeuticActionName,
            String baseUnitCode,
            Boolean allowFraction,
            String taxTypeCode,
            BigDecimal taxRate,
            BigDecimal maxDiscountPct,
            BigDecimal incentivePerPack,
            Integer minStock,
            String shelfLocation,
            String sanitaryRegistration,
            String digemidCode,
            Boolean isPsychotropic,
            Boolean requiresPrescription,
            Integer stockBase,
            BigDecimal avgCost,
            String activeIngredientsSummary,
            List<PresentationDto> presentations,
            List<LotSummaryDto> activeLots
    ) {}

    private static final String PRODUCT_BASE_SELECT = """
            SELECT p.id, p.sku, p.name,
                   p.laboratory_id, COALESCE(l.short_name, l.name, 'S/L') AS laboratory_name,
                   p.therapeutic_action_id, COALESCE(ta.name, '') AS therapeutic_action_name,
                   u.code AS base_unit_code, p.allow_fraction,
                   p.tax_type_code, tt.rate AS tax_rate,
                   p.max_discount_pct, p.incentive_per_pack, p.min_stock,
                   COALESCE(p.shelf_location, '') AS shelf_location,
                   COALESCE(p.sanitary_registration, '') AS sanitary_registration,
                   COALESCE(p.digemid_code, '') AS digemid_code,
                   p.is_psychotropic, p.requires_prescription,
                   COALESCE((
                       SELECT SUM(ls.stock_base)
                       FROM lot_stock ls
                       JOIN lots lt ON lt.id = ls.lot_id
                       WHERE ls.warehouse_id = :whId
                         AND lt.product_id = p.id
                         AND ls.stock_base > 0
                         AND ls.status = 'ACTIVE'
                         AND lt.expiration_date >= CURRENT_DATE
                   ), 0) AS stock_base,
                   COALESCE(sb.avg_cost, 0.0000) AS avg_cost,
                   COALESCE((
                       SELECT STRING_AGG(ai.name || COALESCE(' ' || pai.concentration, ''), ' + ')
                       FROM product_active_ingredients pai
                       JOIN active_ingredients ai ON ai.id = pai.active_ingredient_id
                       WHERE pai.product_id = p.id
                   ), '') AS active_ingredients_summary
            FROM products p
            JOIN units_of_measure u ON u.id = p.base_unit_id
            JOIN tax_types tt ON tt.code = p.tax_type_code
            LEFT JOIN laboratories l ON l.id = p.laboratory_id
            LEFT JOIN therapeutic_actions ta ON ta.id = p.therapeutic_action_id
            LEFT JOIN stock_balances sb ON sb.product_id = p.id AND sb.warehouse_id = :whId
            """;

    public List<ProductSearchDto> searchProducts(String query, Long warehouseId) {
        String q = (query == null || query.isBlank()) ? "%" : "%" + query.trim() + "%";
        Long whId = (warehouseId == null) ? 1L : warehouseId;
        String exactQ = (query == null) ? "" : query.trim();

        String sql = PRODUCT_BASE_SELECT + """
            WHERE p.is_active = TRUE
              AND (
                  p.name ILIKE :q
                  OR p.sku ILIKE :q
                  OR COALESCE(l.name, '') ILIKE :q
                  OR COALESCE(ta.name, '') ILIKE :q
                  OR EXISTS (
                      SELECT 1 FROM product_active_ingredients pai
                      JOIN active_ingredients ai ON ai.id = pai.active_ingredient_id
                      WHERE pai.product_id = p.id AND ai.name ILIKE :q
                  )
                  OR EXISTS (
                      SELECT 1 FROM product_presentations pp
                      JOIN product_barcodes pb ON pb.presentation_id = pp.id
                      WHERE pp.product_id = p.id AND pb.barcode = :exactQ
                  )
              )
            ORDER BY COALESCE(sb.stock_base, 0) DESC, p.name ASC
            LIMIT 50
            """;

        List<Map<String, Object>> rows = jdbc.sql(sql)
                .param("whId", whId)
                .param("q", q)
                .param("exactQ", exactQ)
                .query()
                .listOfRows();

        return hydrateProductDtos(rows, whId);
    }

    public List<ProductSearchDto> findSubstitutes(Long productId, Long warehouseId) {
        Long whId = (warehouseId == null) ? 1L : warehouseId;
        String sql = """
            SELECT DISTINCT p2.id
            FROM product_active_ingredients pai1
            JOIN product_active_ingredients pai2 ON pai2.active_ingredient_id = pai1.active_ingredient_id
            JOIN products p2 ON p2.id = pai2.product_id
            WHERE pai1.product_id = :productId
              AND p2.id <> :productId
              AND p2.is_active = TRUE
              AND EXISTS (
                  SELECT 1 FROM lot_stock ls
                  JOIN lots l ON l.id = ls.lot_id
                  WHERE ls.warehouse_id = :whId
                    AND l.product_id = p2.id
                    AND ls.stock_base > 0
                    AND ls.status = 'ACTIVE'
                    AND l.expiration_date >= CURRENT_DATE
              )
            """;
        List<Long> subIds = jdbc.sql(sql)
                .param("productId", productId)
                .param("whId", whId)
                .query(Long.class)
                .list();
        if (subIds.isEmpty()) {
            return List.of();
        }
        String directSql = PRODUCT_BASE_SELECT + """
            WHERE p.is_active = TRUE
              AND p.id IN (:subIds)
            ORDER BY COALESCE(sb.stock_base, 0) DESC, p.name ASC
            """;
        List<Map<String, Object>> rows = jdbc.sql(directSql)
                .param("whId", whId)
                .param("subIds", subIds)
                .query()
                .listOfRows();
        return hydrateProductDtos(rows, whId);
    }

    private List<ProductSearchDto> hydrateProductDtos(List<Map<String, Object>> rows, Long whId) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Long> productIds = rows.stream()
                .map(r -> ((Number) r.get("id")).longValue())
                .distinct()
                .toList();

        Map<Long, List<PresentationDto>> presentationsByProduct = findPresentationsBatch(productIds);
        Map<Long, List<LotSummaryDto>> lotsByProduct = findActiveLotsBatch(productIds, whId);

        return rows.stream().map(r -> {
            Long productId = ((Number) r.get("id")).longValue();
            return new ProductSearchDto(
                    productId,
                    (String) r.get("sku"),
                    (String) r.get("name"),
                    r.get("laboratory_id") != null ? ((Number) r.get("laboratory_id")).longValue() : null,
                    (String) r.get("laboratory_name"),
                    r.get("therapeutic_action_id") != null ? ((Number) r.get("therapeutic_action_id")).longValue() : null,
                    (String) r.get("therapeutic_action_name"),
                    (String) r.get("base_unit_code"),
                    (Boolean) r.get("allow_fraction"),
                    (String) r.get("tax_type_code"),
                    (BigDecimal) r.get("tax_rate"),
                    (BigDecimal) r.get("max_discount_pct"),
                    (BigDecimal) r.get("incentive_per_pack"),
                    ((Number) r.get("min_stock")).intValue(),
                    (String) r.get("shelf_location"),
                    (String) r.get("sanitary_registration"),
                    (String) r.get("digemid_code"),
                    (Boolean) r.get("is_psychotropic"),
                    (Boolean) r.get("requires_prescription"),
                    ((Number) r.get("stock_base")).intValue(),
                    (BigDecimal) r.get("avg_cost"),
                    (String) r.get("active_ingredients_summary"),
                    presentationsByProduct.getOrDefault(productId, List.of()),
                    lotsByProduct.getOrDefault(productId, List.of())
            );
        }).toList();
    }

    private Map<Long, List<PresentationDto>> findPresentationsBatch(List<Long> productIds) {
        String sql = """
            SELECT pp.product_id, pp.id, pp.unit_id, u.code AS unit_code, u.name AS unit_name,
                   pp.factor_base, pp.price_incl_igv, pp.is_default_sale,
                   COALESCE((SELECT pb.barcode FROM product_barcodes pb WHERE pb.presentation_id = pp.id AND pb.is_active = TRUE LIMIT 1), '') AS barcode
            FROM product_presentations pp
            JOIN units_of_measure u ON u.id = pp.unit_id
            WHERE pp.product_id IN (:productIds) AND pp.is_active = TRUE
            ORDER BY pp.product_id ASC, pp.factor_base ASC
            """;
        List<Map<String, Object>> rows = jdbc.sql(sql)
                .param("productIds", productIds)
                .query()
                .listOfRows();
        Map<Long, List<PresentationDto>> grouped = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            Long pId = ((Number) r.get("product_id")).longValue();
            grouped.computeIfAbsent(pId, k -> new ArrayList<>()).add(new PresentationDto(
                    ((Number) r.get("id")).longValue(),
                    ((Number) r.get("unit_id")).longValue(),
                    (String) r.get("unit_code"),
                    (String) r.get("unit_name"),
                    ((Number) r.get("factor_base")).intValue(),
                    (BigDecimal) r.get("price_incl_igv"),
                    (Boolean) r.get("is_default_sale"),
                    (String) r.get("barcode")
            ));
        }
        return grouped;
    }

    private Map<Long, List<LotSummaryDto>> findActiveLotsBatch(List<Long> productIds, Long warehouseId) {
        String sql = """
            SELECT l.product_id, l.id AS lot_id, l.lot_code, l.expiration_date, ls.stock_base,
                   (l.expiration_date - CURRENT_DATE) AS days_to_expire
            FROM lot_stock ls
            JOIN lots l ON l.id = ls.lot_id
            WHERE ls.warehouse_id = :whId
              AND l.product_id IN (:productIds)
              AND ls.stock_base > 0
              AND ls.status = 'ACTIVE'
              AND l.expiration_date >= CURRENT_DATE
            ORDER BY l.product_id ASC, l.expiration_date ASC, ls.entry_date ASC, l.id ASC
            """;
        List<Map<String, Object>> rows = jdbc.sql(sql)
                .param("whId", warehouseId)
                .param("productIds", productIds)
                .query()
                .listOfRows();
        Map<Long, List<LotSummaryDto>> grouped = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            Long pId = ((Number) r.get("product_id")).longValue();
            long days = ((Number) r.get("days_to_expire")).longValue();
            String sem = days < 0 ? "VENCIDO" : (days <= 30 ? "ROJO_30" : (days <= 90 ? "AMARILLO_90" : "VERDE"));
            grouped.computeIfAbsent(pId, k -> new ArrayList<>()).add(new LotSummaryDto(
                    ((Number) r.get("lot_id")).longValue(),
                    (String) r.get("lot_code"),
                    ((java.sql.Date) r.get("expiration_date")).toLocalDate(),
                    ((Number) r.get("stock_base")).intValue(),
                    days,
                    sem
            ));
        }
        return grouped;
    }

    public Map<String, Object> getCatalogMasters() {
        return Map.of(
                "warehouses", jdbc.sql("SELECT id, branch_id, code, name, is_default_pos FROM warehouses WHERE is_active = TRUE ORDER BY id").query().listOfRows(),
                "laboratories", jdbc.sql("SELECT id, code, name, short_name FROM laboratories WHERE is_active = TRUE ORDER BY name").query().listOfRows(),
                "activeIngredients", jdbc.sql("SELECT id, name, description FROM active_ingredients ORDER BY name").query().listOfRows(),
                "therapeuticActions", jdbc.sql("SELECT id, name, description FROM therapeutic_actions ORDER BY name").query().listOfRows(),
                "pharmaceuticalForms", jdbc.sql("SELECT id, code, name FROM pharmaceutical_forms ORDER BY name").query().listOfRows(),
                "units", jdbc.sql("SELECT id, code, name, sunat_code FROM units_of_measure ORDER BY id").query().listOfRows(),
                "taxTypes", jdbc.sql("SELECT code, rate, sunat_afectacion_code FROM tax_types ORDER BY code").query().listOfRows(),
                "suppliers", jdbc.sql("SELECT id, ruc, business_name, payment_terms_days FROM suppliers WHERE is_active = TRUE ORDER BY business_name").query().listOfRows(),
                "doctors", jdbc.sql("SELECT id, cmp_number, full_name, specialty FROM doctors WHERE is_active = TRUE ORDER BY full_name").query().listOfRows()
        );
    }

    // ==================== MAESTROS FARMACEUTICOS ====================

    public List<Map<String, Object>> listLaboratories() {
        return jdbc.sql("""
            SELECT l.id, l.code, l.name, l.short_name, l.is_active,
                   (SELECT COUNT(*) FROM products p WHERE p.laboratory_id = l.id) AS product_count
            FROM laboratories l
            ORDER BY l.is_active DESC, l.name ASC
            """).query().listOfRows();
    }

    @Transactional
    public Map<String, Object> createLaboratory(String code, String name, String shortName, Long userId) {
        String cleanCode = code != null ? code.trim().toUpperCase() : "";
        if (cleanCode.isBlank() || cleanCode.length() > 20) {
            throw new BusinessException("El código del laboratorio es obligatorio (máximo 20 caracteres).");
        }
        String cleanName = name != null ? name.trim().toUpperCase() : "";
        if (cleanName.isBlank()) {
            throw new BusinessException("El nombre del laboratorio es obligatorio.");
        }
        String rawShort = blankToNull(shortName);
        String cleanShort = rawShort != null ? rawShort.toUpperCase() : null;

        Long dupCode = jdbc.sql("SELECT COUNT(*) FROM laboratories WHERE LOWER(code) = LOWER(:code)")
                .param("code", cleanCode).query(Long.class).single();
        if (dupCode > 0) {
            throw new BusinessException("Ya existe un laboratorio con el código '" + cleanCode + "'.");
        }

        Long dupName = jdbc.sql("SELECT COUNT(*) FROM laboratories WHERE LOWER(name) = LOWER(:name)")
                .param("name", cleanName).query(Long.class).single();
        if (dupName > 0) {
            throw new BusinessException("Ya existe un laboratorio con el nombre '" + cleanName + "'.");
        }

        Long id = jdbc.sql("""
            INSERT INTO laboratories (code, name, short_name, is_active)
            VALUES (:code, :name, :shortName, TRUE)
            RETURNING id
            """)
                .param("code", cleanCode)
                .param("name", cleanName)
                .param("shortName", cleanShort)
                .query(Long.class)
                .single();

        Long effectiveUser = userId != null ? userId : 1L;
        auditService.recordAudit(
                effectiveUser,
                effectiveUser,
                "LABORATORY_CREATED",
                "laboratories",
                id,
                null,
                Map.of("code", cleanCode, "name", cleanName)
        );

        return Map.of("id", id, "code", cleanCode, "name", cleanName, "status", "CREATED");
    }

    @Transactional
    public Map<String, Object> updateLaboratory(Long id, String code, String name, String shortName, Boolean isActive, Long userId) {
        Map<String, Object> cur = jdbc.sql("""
            SELECT id, code, name, short_name, is_active
            FROM laboratories
            WHERE id = :id
            FOR UPDATE
            """)
                .param("id", id)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Laboratorio no encontrado: #" + id));

        String nextCode = (code != null && !code.isBlank())
                ? code.trim().toUpperCase()
                : String.valueOf(cur.get("code"));
        if (nextCode.length() > 20) {
            throw new BusinessException("El código del laboratorio no puede superar los 20 caracteres.");
        }
        Long dupCode = jdbc.sql("SELECT COUNT(*) FROM laboratories WHERE LOWER(code) = LOWER(:code) AND id <> :id")
                .param("code", nextCode)
                .param("id", id)
                .query(Long.class)
                .single();
        if (dupCode > 0) {
            throw new BusinessException("Ya existe otro laboratorio con el código '" + nextCode + "'.");
        }

        String nextName = (name != null && !name.isBlank())
                ? name.trim().toUpperCase()
                : String.valueOf(cur.get("name"));
        Long dupName = jdbc.sql("SELECT COUNT(*) FROM laboratories WHERE LOWER(name) = LOWER(:name) AND id <> :id")
                .param("name", nextName)
                .param("id", id)
                .query(Long.class)
                .single();
        if (dupName > 0) {
            throw new BusinessException("Ya existe otro laboratorio con el nombre '" + nextName + "'.");
        }

        String rawShort = blankToNull(shortName);
        String nextShort = rawShort != null ? rawShort.toUpperCase() : null;
        boolean nextActive = isActive != null ? isActive : Boolean.TRUE.equals(cur.get("is_active"));

        jdbc.sql("""
            UPDATE laboratories
            SET code = :code,
                name = :name,
                short_name = :shortName,
                is_active = :active
            WHERE id = :id
            """)
                .param("code", nextCode)
                .param("name", nextName)
                .param("shortName", nextShort)
                .param("active", nextActive)
                .param("id", id)
                .update();

        Long effectiveUser = userId != null ? userId : 1L;
        auditService.recordAudit(
                effectiveUser,
                effectiveUser,
                "LABORATORY_UPDATED",
                "laboratories",
                id,
                Map.of("code", cur.get("code"), "name", cur.get("name"), "isActive", cur.get("is_active")),
                Map.of("code", nextCode, "name", nextName, "isActive", nextActive)
        );

        return Map.of("id", id, "code", nextCode, "name", nextName, "isActive", nextActive, "status", "UPDATED");
    }

    public List<Map<String, Object>> listTherapeuticActions() {
        return jdbc.sql("""
            SELECT ta.id, ta.name, ta.description,
                   (SELECT COUNT(*) FROM products p WHERE p.therapeutic_action_id = ta.id) AS product_count
            FROM therapeutic_actions ta
            ORDER BY ta.name ASC
            """).query().listOfRows();
    }

    @Transactional
    public Map<String, Object> createTherapeuticAction(String name, String description, Long userId) {
        String cleanName = name != null ? name.trim().toUpperCase() : "";
        if (cleanName.isBlank()) {
            throw new BusinessException("El nombre de la acción terapéutica es obligatorio.");
        }
        String cleanDesc = blankToNull(description);

        Long dup = jdbc.sql("SELECT COUNT(*) FROM therapeutic_actions WHERE LOWER(name) = LOWER(:name)")
                .param("name", cleanName).query(Long.class).single();
        if (dup > 0) {
            throw new BusinessException("Ya existe una acción terapéutica con el nombre '" + cleanName + "'.");
        }

        Long id = jdbc.sql("""
            INSERT INTO therapeutic_actions (name, description)
            VALUES (:name, :desc)
            RETURNING id
            """)
                .param("name", cleanName)
                .param("desc", cleanDesc)
                .query(Long.class)
                .single();

        Long effectiveUser = userId != null ? userId : 1L;
        auditService.recordAudit(
                effectiveUser,
                effectiveUser,
                "THERAPEUTIC_ACTION_CREATED",
                "therapeutic_actions",
                id,
                null,
                Map.of("name", cleanName)
        );

        return Map.of("id", id, "name", cleanName, "status", "CREATED");
    }

    @Transactional
    public Map<String, Object> updateTherapeuticAction(Long id, String name, String description, Long userId) {
        Map<String, Object> cur = jdbc.sql("""
            SELECT id, name, description
            FROM therapeutic_actions
            WHERE id = :id
            FOR UPDATE
            """)
                .param("id", id)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Acción terapéutica no encontrada: #" + id));

        String nextName = name != null ? name.trim().toUpperCase() : "";
        if (nextName.isBlank()) {
            throw new BusinessException("El nombre de la acción terapéutica es obligatorio.");
        }
        Long dup = jdbc.sql("SELECT COUNT(*) FROM therapeutic_actions WHERE LOWER(name) = LOWER(:name) AND id <> :id")
                .param("name", nextName)
                .param("id", id)
                .query(Long.class)
                .single();
        if (dup > 0) {
            throw new BusinessException("Ya existe otra acción terapéutica con el nombre '" + nextName + "'.");
        }

        String nextDesc = blankToNull(description);
        jdbc.sql("""
            UPDATE therapeutic_actions
            SET name = :name,
                description = :desc
            WHERE id = :id
            """)
                .param("name", nextName)
                .param("desc", nextDesc)
                .param("id", id)
                .update();

        Long effectiveUser = userId != null ? userId : 1L;
        auditService.recordAudit(
                effectiveUser,
                effectiveUser,
                "THERAPEUTIC_ACTION_UPDATED",
                "therapeutic_actions",
                id,
                Map.of("name", cur.get("name")),
                Map.of("name", nextName)
        );

        return Map.of("id", id, "name", nextName, "status", "UPDATED");
    }

    public List<Map<String, Object>> listActiveIngredients() {
        return jdbc.sql("""
            SELECT ai.id, ai.name, ai.description,
                   (SELECT COUNT(*) FROM product_active_ingredients pai WHERE pai.active_ingredient_id = ai.id) AS product_count
            FROM active_ingredients ai
            ORDER BY ai.name ASC
            """).query().listOfRows();
    }

    @Transactional
    public Map<String, Object> createActiveIngredient(String name, String description, Long userId) {
        String cleanName = name != null ? name.trim().toUpperCase() : "";
        if (cleanName.isBlank()) {
            throw new BusinessException("El nombre del principio activo (DCI) es obligatorio.");
        }
        String cleanDesc = blankToNull(description);

        Long dup = jdbc.sql("SELECT COUNT(*) FROM active_ingredients WHERE LOWER(name) = LOWER(:name)")
                .param("name", cleanName).query(Long.class).single();
        if (dup > 0) {
            throw new BusinessException("Ya existe un principio activo (DCI) con el nombre '" + cleanName + "'.");
        }

        Long id = jdbc.sql("""
            INSERT INTO active_ingredients (name, description)
            VALUES (:name, :desc)
            RETURNING id
            """)
                .param("name", cleanName)
                .param("desc", cleanDesc)
                .query(Long.class)
                .single();

        Long effectiveUser = userId != null ? userId : 1L;
        auditService.recordAudit(
                effectiveUser,
                effectiveUser,
                "ACTIVE_INGREDIENT_CREATED",
                "active_ingredients",
                id,
                null,
                Map.of("name", cleanName)
        );

        return Map.of("id", id, "name", cleanName, "status", "CREATED");
    }

    @Transactional
    public Map<String, Object> updateActiveIngredient(Long id, String name, String description, Long userId) {
        Map<String, Object> cur = jdbc.sql("""
            SELECT id, name, description
            FROM active_ingredients
            WHERE id = :id
            FOR UPDATE
            """)
                .param("id", id)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Principio activo (DCI) no encontrado: #" + id));

        String nextName = name != null ? name.trim().toUpperCase() : "";
        if (nextName.isBlank()) {
            throw new BusinessException("El nombre del principio activo (DCI) es obligatorio.");
        }
        Long dup = jdbc.sql("SELECT COUNT(*) FROM active_ingredients WHERE LOWER(name) = LOWER(:name) AND id <> :id")
                .param("name", nextName)
                .param("id", id)
                .query(Long.class)
                .single();
        if (dup > 0) {
            throw new BusinessException("Ya existe otro principio activo (DCI) con el nombre '" + nextName + "'.");
        }

        String nextDesc = blankToNull(description);
        jdbc.sql("""
            UPDATE active_ingredients
            SET name = :name,
                description = :desc
            WHERE id = :id
            """)
                .param("name", nextName)
                .param("desc", nextDesc)
                .param("id", id)
                .update();

        Long effectiveUser = userId != null ? userId : 1L;
        auditService.recordAudit(
                effectiveUser,
                effectiveUser,
                "ACTIVE_INGREDIENT_UPDATED",
                "active_ingredients",
                id,
                Map.of("name", cur.get("name")),
                Map.of("name", nextName)
        );

        return Map.of("id", id, "name", nextName, "status", "UPDATED");
    }

    public record CreatePresentationReq(Long unitId, Integer factorBase, BigDecimal priceInclIgv, Boolean isDefaultSale, String barcode) {}
    public record CreateIngredientReq(Long activeIngredientId, String concentration) {}
    public record CreateProductRequest(
            String sku,
            String name,
            Long laboratoryId,
            Long therapeuticActionId,
            Long pharmaceuticalFormId,
            Long baseUnitId,
            Boolean allowFraction,
            String taxTypeCode,
            BigDecimal maxDiscountPct,
            BigDecimal incentivePerPack,
            Integer minStock,
            String shelfLocation,
            String sanitaryRegistration,
            String digemidCode,
            Boolean isPsychotropic,
            Boolean requiresPrescription,
            List<CreatePresentationReq> presentations,
            List<CreateIngredientReq> ingredients
    ) {
        public CreateProductRequest(
                String sku,
                String name,
                Long laboratoryId,
                Long therapeuticActionId,
                Long pharmaceuticalFormId,
                Long baseUnitId,
                Boolean allowFraction,
                String taxTypeCode,
                BigDecimal maxDiscountPct,
                BigDecimal incentivePerPack,
                Integer minStock,
                String shelfLocation,
                String sanitaryRegistration,
                Boolean isPsychotropic,
                Boolean requiresPrescription,
                List<CreatePresentationReq> presentations,
                List<CreateIngredientReq> ingredients
        ) {
            this(sku, name, laboratoryId, therapeuticActionId, pharmaceuticalFormId, baseUnitId, allowFraction,
                    taxTypeCode, maxDiscountPct, incentivePerPack, minStock, shelfLocation, sanitaryRegistration,
                    null, isPsychotropic, requiresPrescription, presentations, ingredients);
        }
    }

    public record UpdateProductRequest(
            String name,
            Long laboratoryId,
            Long therapeuticActionId,
            Long pharmaceuticalFormId,
            Boolean allowFraction,
            BigDecimal maxDiscountPct,
            BigDecimal incentivePerPack,
            Integer minStock,
            String shelfLocation,
            String sanitaryRegistration,
            String digemidCode,
            Boolean isPsychotropic,
            Boolean requiresPrescription,
            Boolean isActive
    ) {
        public UpdateProductRequest(
                String name,
                Long laboratoryId,
                Long therapeuticActionId,
                Long pharmaceuticalFormId,
                Boolean allowFraction,
                BigDecimal maxDiscountPct,
                BigDecimal incentivePerPack,
                Integer minStock,
                String shelfLocation,
                String sanitaryRegistration,
                Boolean isPsychotropic,
                Boolean requiresPrescription,
                Boolean isActive
        ) {
            this(name, laboratoryId, therapeuticActionId, pharmaceuticalFormId, allowFraction, maxDiscountPct,
                    incentivePerPack, minStock, shelfLocation, sanitaryRegistration, null,
                    isPsychotropic, requiresPrescription, isActive);
        }
    }

    @Transactional
    public Long createProduct(CreateProductRequest req) {
        return createProduct(req, 1L);
    }

    @Transactional
    public Long createProduct(CreateProductRequest req, Long userId) {
        if (req.presentations() == null || req.presentations().isEmpty()) {
            throw new BusinessException("El producto debe tener al menos una presentacion de venta");
        }
        if (req.sku() == null || req.sku().isBlank() || req.name() == null || req.name().isBlank()) {
            throw new BusinessException("SKU y nombre del producto son obligatorios.");
        }
        Long effectiveUser = userId != null ? userId : 1L;
        String cleanDigemid = blankToNull(req.digemidCode());
        if (cleanDigemid != null) {
            cleanDigemid = cleanDigemid.toUpperCase();
        }
        Long productId = jdbc.sql("""
            INSERT INTO products (
                sku, name, laboratory_id, therapeutic_action_id, pharmaceutical_form_id,
                base_unit_id, allow_fraction, tax_type_code, max_discount_pct, incentive_per_pack,
                min_stock, shelf_location, sanitary_registration, digemid_code, is_psychotropic, requires_prescription
            ) VALUES (
                :sku, :name, :labId, :taId, :pfId,
                :baseUnitId, :allowFraction, :taxTypeCode, :maxDiscount, :incentive,
                :minStock, :shelf, :sanitary, :digemid, :psycho, :prescription
            ) RETURNING id
            """)
                .param("sku", req.sku().trim().toUpperCase())
                .param("name", req.name().trim().toUpperCase())
                .param("labId", req.laboratoryId())
                .param("taId", req.therapeuticActionId())
                .param("pfId", req.pharmaceuticalFormId())
                .param("baseUnitId", req.baseUnitId())
                .param("allowFraction", req.allowFraction() != null ? req.allowFraction() : false)
                .param("taxTypeCode", req.taxTypeCode() != null ? req.taxTypeCode() : "GRAVADO")
                .param("maxDiscount", req.maxDiscountPct() != null ? req.maxDiscountPct() : BigDecimal.ZERO)
                .param("incentive", req.incentivePerPack() != null ? req.incentivePerPack() : BigDecimal.ZERO)
                .param("minStock", req.minStock() != null ? req.minStock() : 0)
                .param("shelf", req.shelfLocation())
                .param("sanitary", req.sanitaryRegistration())
                .param("digemid", cleanDigemid)
                .param("psycho", req.isPsychotropic() != null ? req.isPsychotropic() : false)
                .param("prescription", req.requiresPrescription() != null ? req.requiresPrescription() : false)
                .query(Long.class)
                .single();

        for (CreatePresentationReq p : req.presentations()) {
            Long presId = jdbc.sql("""
                INSERT INTO product_presentations (product_id, unit_id, factor_base, price_incl_igv, is_default_sale)
                VALUES (:prodId, :unitId, :factor, :price, :isDef)
                RETURNING id
                """)
                    .param("prodId", productId)
                    .param("unitId", p.unitId())
                    .param("factor", p.factorBase())
                    .param("price", p.priceInclIgv())
                    .param("isDef", p.isDefaultSale() != null ? p.isDefaultSale() : false)
                    .query(Long.class)
                    .single();

            if (p.barcode() != null && !p.barcode().isBlank()) {
                jdbc.sql("INSERT INTO product_barcodes (presentation_id, barcode) VALUES (:presId, :bc)")
                        .param("presId", presId)
                        .param("bc", p.barcode().trim())
                        .update();
            }
        }

        if (req.ingredients() != null) {
            for (CreateIngredientReq ing : req.ingredients()) {
                jdbc.sql("""
                    INSERT INTO product_active_ingredients (product_id, active_ingredient_id, concentration)
                    VALUES (:prodId, :ingId, :conc)
                    ON CONFLICT DO NOTHING
                    """)
                        .param("prodId", productId)
                        .param("ingId", ing.activeIngredientId())
                        .param("conc", ing.concentration())
                        .update();
            }
        }

        auditService.recordAudit(
                effectiveUser,
                effectiveUser,
                "PRODUCT_CREATED",
                "products",
                productId,
                null,
                Map.of("sku", req.sku().trim().toUpperCase(), "name", req.name().trim().toUpperCase())
        );

        return productId;
    }

    @Transactional
    public Map<String, Object> updateProduct(Long productId, UpdateProductRequest req, Long userId) {
        Map<String, Object> prev = jdbc.sql("""
            SELECT id, sku, name, allow_fraction, max_discount_pct, min_stock, is_active
            FROM products WHERE id = :id FOR UPDATE
            """)
                .param("id", productId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Producto no encontrado: #" + productId));

        String nextName = (req.name() != null && !req.name().isBlank())
                ? req.name().trim().toUpperCase()
                : String.valueOf(prev.get("name"));

        jdbc.sql("""
            UPDATE products
            SET name = :name,
                laboratory_id = COALESCE(:labId, laboratory_id),
                therapeutic_action_id = COALESCE(:taId, therapeutic_action_id),
                pharmaceutical_form_id = COALESCE(:pfId, pharmaceutical_form_id),
                allow_fraction = COALESCE(:allowFraction, allow_fraction),
                max_discount_pct = COALESCE(:maxDiscount, max_discount_pct),
                incentive_per_pack = COALESCE(:incentive, incentive_per_pack),
                min_stock = COALESCE(:minStock, min_stock),
                shelf_location = COALESCE(:shelf, shelf_location),
                sanitary_registration = COALESCE(:sanitary, sanitary_registration),
                digemid_code = COALESCE(:digemid, digemid_code),
                is_psychotropic = COALESCE(:psycho, is_psychotropic),
                requires_prescription = COALESCE(:prescription, requires_prescription),
                is_active = COALESCE(:active, is_active)
            WHERE id = :id
            """)
                .param("name", nextName)
                .param("labId", req.laboratoryId())
                .param("taId", req.therapeuticActionId())
                .param("pfId", req.pharmaceuticalFormId())
                .param("allowFraction", req.allowFraction())
                .param("maxDiscount", req.maxDiscountPct())
                .param("incentive", req.incentivePerPack())
                .param("minStock", req.minStock())
                .param("shelf", req.shelfLocation())
                .param("sanitary", req.sanitaryRegistration())
                .param("digemid", req.digemidCode() != null ? (req.digemidCode().isBlank() ? null : req.digemidCode().trim().toUpperCase()) : null)
                .param("psycho", req.isPsychotropic())
                .param("prescription", req.requiresPrescription())
                .param("active", req.isActive())
                .param("id", productId)
                .update();

        Long effectiveUser = userId != null ? userId : 1L;
        auditService.recordAudit(
                effectiveUser,
                effectiveUser,
                "PRODUCT_UPDATED",
                "products",
                productId,
                Map.of("name", prev.get("name"), "isActive", prev.get("is_active")),
                Map.of("name", nextName, "isActive", req.isActive() != null ? req.isActive() : prev.get("is_active"))
        );

        return Map.of("id", productId, "status", "UPDATED");
    }

    @Transactional
    public Map<String, Object> updatePresentationPrice(Long presentationId, BigDecimal newPriceInput, Long userId) {
        if (newPriceInput == null || newPriceInput.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException("El nuevo precio de venta debe ser mayor o igual a 0.");
        }
        BigDecimal newPrice = newPriceInput.setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        Long effectiveUser = userId != null ? userId : 1L;

        Map<String, Object> pres = jdbc.sql("""
            SELECT id, product_id, price_incl_igv
            FROM product_presentations
            WHERE id = :id
            FOR UPDATE
            """)
                .param("id", presentationId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Presentación no encontrada: #" + presentationId));

        Long productId = ((Number) pres.get("product_id")).longValue();
        BigDecimal oldPrice = ((BigDecimal) pres.get("price_incl_igv"))
                .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);

        jdbc.sql("UPDATE product_presentations SET price_incl_igv = :price WHERE id = :id")
                .param("price", newPrice)
                .param("id", presentationId)
                .update();

        jdbc.sql("""
            INSERT INTO price_history (presentation_id, old_price, new_price, changed_by)
            VALUES (:presId, :oldPrice, :newPrice, :userId)
            """)
                .param("presId", presentationId)
                .param("oldPrice", oldPrice)
                .param("newPrice", newPrice)
                .param("userId", effectiveUser)
                .update();

        auditService.recordAudit(
                effectiveUser,
                effectiveUser,
                "PRICE_CHANGE",
                "product_presentations",
                presentationId,
                Map.of("productId", productId, "priceInclIgv", oldPrice),
                Map.of("productId", productId, "priceInclIgv", newPrice)
        );

        return Map.of(
                "presentationId", presentationId,
                "productId", productId,
                "oldPrice", oldPrice,
                "newPrice", newPrice,
                "status", "UPDATED"
        );
    }

    public List<Map<String, Object>> getProductPriceHistory(Long productId) {
        return jdbc.sql("""
            SELECT ph.id, ph.presentation_id, uom.code AS unit_code, pp.factor_base,
                   ph.old_price, ph.new_price, ph.changed_at,
                   u.username AS changed_by_username, u.full_name AS changed_by_name
            FROM price_history ph
            JOIN product_presentations pp ON pp.id = ph.presentation_id
            JOIN units_of_measure uom ON uom.id = pp.unit_id
            JOIN users u ON u.id = ph.changed_by
            WHERE pp.product_id = :prodId
            ORDER BY ph.changed_at DESC, ph.id DESC
            LIMIT 30
            """)
                .param("prodId", productId)
                .query()
                .listOfRows();
    }

    @Transactional
    public Map<String, Object> addPresentation(Long productId, CreatePresentationReq req, Long userId) {
        if (req == null || req.unitId() == null) {
            throw new BusinessException("La unidad de medida de la presentación es obligatoria.");
        }
        if (req.factorBase() == null || req.factorBase() < 1) {
            throw new BusinessException("El factor base debe ser un entero mayor o igual a 1.");
        }
        if (req.priceInclIgv() == null || req.priceInclIgv().compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException("El PVP (Inc. IGV) debe ser mayor o igual a 0.");
        }

        Map<String, Object> prod = jdbc.sql("SELECT id, sku FROM products WHERE id = :id FOR UPDATE")
                .param("id", productId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Producto no encontrado: #" + productId));

        Long dupUnit = jdbc.sql("SELECT COUNT(*) FROM product_presentations WHERE product_id = :pid AND unit_id = :uid")
                .param("pid", productId)
                .param("uid", req.unitId())
                .query(Long.class)
                .single();
        if (dupUnit > 0) {
            throw new BusinessException("Este producto ya tiene registrada una presentación con esa unidad de medida.");
        }

        String cleanBarcode = (req.barcode() != null && !req.barcode().isBlank()) ? req.barcode().trim() : null;
        if (cleanBarcode != null) {
            Long dupBc = jdbc.sql("SELECT COUNT(*) FROM product_barcodes WHERE barcode = :bc")
                    .param("bc", cleanBarcode)
                    .query(Long.class)
                    .single();
            if (dupBc > 0) {
                throw new BusinessException("El código de barras '" + cleanBarcode + "' ya está asignado a otra presentación.");
            }
        }

        boolean isDef = Boolean.TRUE.equals(req.isDefaultSale());
        if (isDef) {
            jdbc.sql("UPDATE product_presentations SET is_default_sale = FALSE WHERE product_id = :pid AND is_default_sale = TRUE")
                    .param("pid", productId)
                    .update();
        }

        BigDecimal normalizedPrice = req.priceInclIgv().setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        Long presId = jdbc.sql("""
            INSERT INTO product_presentations (product_id, unit_id, factor_base, price_incl_igv, is_default_sale)
            VALUES (:pid, :uid, :factor, :price, :isDef)
            RETURNING id
            """)
                .param("pid", productId)
                .param("uid", req.unitId())
                .param("factor", req.factorBase())
                .param("price", normalizedPrice)
                .param("isDef", isDef)
                .query(Long.class)
                .single();

        if (cleanBarcode != null) {
            jdbc.sql("INSERT INTO product_barcodes (presentation_id, barcode) VALUES (:presId, :bc)")
                    .param("presId", presId)
                    .param("bc", cleanBarcode)
                    .update();
        }

        Long effectiveUser = userId != null ? userId : 1L;
        jdbc.sql("""
            INSERT INTO price_history (presentation_id, old_price, new_price, changed_by)
            VALUES (:presId, NULL, :newPrice, :userId)
            """)
                .param("presId", presId)
                .param("newPrice", normalizedPrice)
                .param("userId", effectiveUser)
                .update();

        auditService.recordAudit(
                effectiveUser,
                effectiveUser,
                "PRESENTATION_CREATED",
                "product_presentations",
                presId,
                null,
                Map.of(
                        "productId", productId,
                        "sku", prod.get("sku"),
                        "unitId", req.unitId(),
                        "factorBase", req.factorBase(),
                        "priceInclIgv", normalizedPrice,
                        "isDefaultSale", isDef
                )
        );

        return Map.of("id", presId, "productId", productId, "status", "CREATED");
    }

    private static String blankToNull(String val) {
        return (val == null || val.isBlank()) ? null : val.trim();
    }
}
