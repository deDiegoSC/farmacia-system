package pe.farmacia.erp.modules.catalog;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.farmacia.erp.common.BusinessException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Service
public class CatalogService {

    private final JdbcClient jdbc;

    public CatalogService(JdbcClient jdbc) {
        this.jdbc = jdbc;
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
            Boolean isPsychotropic,
            Boolean requiresPrescription,
            Integer stockBase,
            BigDecimal avgCost,
            String activeIngredientsSummary,
            List<PresentationDto> presentations,
            List<LotSummaryDto> activeLots
    ) {}

    public List<ProductSearchDto> searchProducts(String query, Long warehouseId) {
        String q = (query == null || query.isBlank()) ? "%" : "%" + query.trim() + "%";
        Long whId = (warehouseId == null) ? 1L : warehouseId;

        String sql = """
            SELECT p.id, p.sku, p.name,
                   p.laboratory_id, COALESCE(l.short_name, l.name, 'S/L') AS laboratory_name,
                   p.therapeutic_action_id, COALESCE(ta.name, '') AS therapeutic_action_name,
                   u.code AS base_unit_code, p.allow_fraction,
                   p.tax_type_code, tt.rate AS tax_rate,
                   p.max_discount_pct, p.incentive_per_pack, p.min_stock,
                   COALESCE(p.shelf_location, '') AS shelf_location,
                   COALESCE(p.sanitary_registration, '') AS sanitary_registration,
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

        String exactQ = (query == null) ? "" : query.trim();

        List<Map<String, Object>> rows = jdbc.sql(sql)
                .param("whId", whId)
                .param("q", q)
                .param("exactQ", exactQ)
                .query()
                .listOfRows();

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
                    (Boolean) r.get("is_psychotropic"),
                    (Boolean) r.get("requires_prescription"),
                    ((Number) r.get("stock_base")).intValue(),
                    (BigDecimal) r.get("avg_cost"),
                    (String) r.get("active_ingredients_summary"),
                    findPresentations(productId),
                    findActiveLots(productId, whId)
            );
        }).toList();
    }

    public List<ProductSearchDto> findSubstitutes(Long productId, Long warehouseId) {
        Long whId = (warehouseId == null) ? 1L : warehouseId;
        String sql = """
            SELECT DISTINCT p2.id
            FROM product_active_ingredients pai1
            JOIN product_active_ingredients pai2 ON pai2.active_ingredient_id = pai1.active_ingredient_id
            JOIN products p2 ON p2.id = pai2.product_id
            LEFT JOIN stock_balances sb ON sb.product_id = p2.id AND sb.warehouse_id = :whId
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
        return searchProducts("", whId).stream()
                .filter(p -> subIds.contains(p.id()))
                .toList();
    }

    private List<PresentationDto> findPresentations(Long productId) {
        String sql = """
            SELECT pp.id, pp.unit_id, u.code AS unit_code, u.name AS unit_name,
                   pp.factor_base, pp.price_incl_igv, pp.is_default_sale,
                   COALESCE((SELECT pb.barcode FROM product_barcodes pb WHERE pb.presentation_id = pp.id AND pb.is_active = TRUE LIMIT 1), '') AS barcode
            FROM product_presentations pp
            JOIN units_of_measure u ON u.id = pp.unit_id
            WHERE pp.product_id = :productId AND pp.is_active = TRUE
            ORDER BY pp.factor_base ASC
            """;
        return jdbc.sql(sql)
                .param("productId", productId)
                .query((rs, rowNum) -> new PresentationDto(
                        rs.getLong("id"),
                        rs.getLong("unit_id"),
                        rs.getString("unit_code"),
                        rs.getString("unit_name"),
                        rs.getInt("factor_base"),
                        rs.getBigDecimal("price_incl_igv"),
                        rs.getBoolean("is_default_sale"),
                        rs.getString("barcode")
                )).list();
    }

    private List<LotSummaryDto> findActiveLots(Long productId, Long warehouseId) {
        String sql = """
            SELECT l.id AS lot_id, l.lot_code, l.expiration_date, ls.stock_base,
                   (l.expiration_date - CURRENT_DATE) AS days_to_expire
            FROM lot_stock ls
            JOIN lots l ON l.id = ls.lot_id
            WHERE ls.warehouse_id = :whId
              AND l.product_id = :productId
              AND ls.stock_base > 0
              AND ls.status = 'ACTIVE'
              AND l.expiration_date >= CURRENT_DATE
            ORDER BY l.expiration_date ASC, ls.entry_date ASC, l.id ASC
            """;
        return jdbc.sql(sql)
                .param("whId", warehouseId)
                .param("productId", productId)
                .query((rs, rowNum) -> {
                    long days = rs.getLong("days_to_expire");
                    String sem = days < 0 ? "VENCIDO" : (days <= 30 ? "ROJO_30" : (days <= 90 ? "AMARILLO_90" : "VERDE"));
                    return new LotSummaryDto(
                            rs.getLong("lot_id"),
                            rs.getString("lot_code"),
                            rs.getDate("expiration_date").toLocalDate(),
                            rs.getInt("stock_base"),
                            days,
                            sem
                    );
                }).list();
    }

    public Map<String, Object> getCatalogMasters() {
        return Map.of(
                "warehouses", jdbc.sql("SELECT id, branch_id, code, name, is_default_pos FROM warehouses WHERE is_active = TRUE ORDER BY id").query().listOfRows(),
                "laboratories", jdbc.sql("SELECT id, code, name, short_name FROM laboratories WHERE is_active = TRUE ORDER BY name").query().listOfRows(),
                "activeIngredients", jdbc.sql("SELECT id, name FROM active_ingredients ORDER BY name").query().listOfRows(),
                "therapeuticActions", jdbc.sql("SELECT id, name FROM therapeutic_actions ORDER BY name").query().listOfRows(),
                "pharmaceuticalForms", jdbc.sql("SELECT id, code, name FROM pharmaceutical_forms ORDER BY name").query().listOfRows(),
                "units", jdbc.sql("SELECT id, code, name, sunat_code FROM units_of_measure ORDER BY id").query().listOfRows(),
                "taxTypes", jdbc.sql("SELECT code, rate, sunat_afectacion_code FROM tax_types ORDER BY code").query().listOfRows(),
                "suppliers", jdbc.sql("SELECT id, ruc, business_name, payment_terms_days FROM suppliers WHERE is_active = TRUE ORDER BY business_name").query().listOfRows(),
                "doctors", jdbc.sql("SELECT id, cmp_number, full_name, specialty FROM doctors WHERE is_active = TRUE ORDER BY full_name").query().listOfRows()
        );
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
            Boolean isPsychotropic,
            Boolean requiresPrescription,
            List<CreatePresentationReq> presentations,
            List<CreateIngredientReq> ingredients
    ) {}

    @Transactional
    public Long createProduct(CreateProductRequest req) {
        if (req.presentations() == null || req.presentations().isEmpty()) {
            throw new BusinessException("El producto debe tener al menos una presentacion de venta");
        }
        Long productId = jdbc.sql("""
            INSERT INTO products (
                sku, name, laboratory_id, therapeutic_action_id, pharmaceutical_form_id,
                base_unit_id, allow_fraction, tax_type_code, max_discount_pct, incentive_per_pack,
                min_stock, shelf_location, sanitary_registration, is_psychotropic, requires_prescription
            ) VALUES (
                :sku, :name, :labId, :taId, :pfId,
                :baseUnitId, :allowFraction, :taxTypeCode, :maxDiscount, :incentive,
                :minStock, :shelf, :sanitary, :psycho, :prescription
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

        return productId;
    }
}
