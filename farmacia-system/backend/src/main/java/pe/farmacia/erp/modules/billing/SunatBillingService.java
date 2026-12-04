package pe.farmacia.erp.modules.billing;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.SupervisorAuditService;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class SunatBillingService {

    private final JdbcClient jdbc;
    private final BillingGateway billingGateway;
    private final UblXmlGenerator xmlGenerator;
    private final SupervisorAuditService auditService;
    private final TransactionTemplate requiresNewTx;

    @Value("${sunat.worker.max-retries:5}")
    private int maxRetries;

    @Value("${sunat.worker.enabled:true}")
    private boolean workerEnabled;

    public SunatBillingService(
            JdbcClient jdbc,
            BillingGateway billingGateway,
            UblXmlGenerator xmlGenerator,
            SupervisorAuditService auditService,
            PlatformTransactionManager txManager
    ) {
        this.jdbc = jdbc;
        this.billingGateway = billingGateway;
        this.xmlGenerator = xmlGenerator;
        this.auditService = auditService;
        this.requiresNewTx = new TransactionTemplate(txManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public List<Map<String, Object>> listSubmissions(String status, String kind) {
        String statusFilter = (status == null || status.isBlank() || "ALL".equalsIgnoreCase(status)) ? "" : status.trim();
        String kindFilter = (kind == null || kind.isBlank() || "ALL".equalsIgnoreCase(kind)) ? "" : kind.trim();

        return jdbc.sql("""
            SELECT s.id,
                   s.branch_id,
                   s.kind,
                   s.reference_date,
                   s.xml_filename,
                   s.xml_hash,
                   s.ticket,
                   s.cdr_code,
                   s.cdr_description,
                   s.status,
                   s.retry_count,
                   s.last_sent_at,
                   s.created_at,
                   COALESCE((
                       SELECT STRING_AGG(sal.doc_type || ' ' || TRIM(sal.series) || '-' || LPAD(sal.number::text, 8, '0'), ', ' ORDER BY sal.id)
                       FROM sunat_submission_items ssi
                       JOIN sales sal ON sal.id = ssi.sale_id
                       WHERE ssi.submission_id = s.id
                   ), '') AS documents_summary,
                   (
                       SELECT MIN(ssi.sale_id)
                       FROM sunat_submission_items ssi
                       WHERE ssi.submission_id = s.id
                   ) AS primary_sale_id,
                   COALESCE((
                       SELECT STRING_AGG(DISTINCT c.full_name, ', ')
                       FROM sunat_submission_items ssi
                       JOIN sales sal ON sal.id = ssi.sale_id
                       JOIN customers c ON c.id = sal.customer_id
                       WHERE ssi.submission_id = s.id
                   ), '') AS customer_summary,
                   COALESCE((
                       SELECT SUM(sal.total)
                       FROM sunat_submission_items ssi
                       JOIN sales sal ON sal.id = ssi.sale_id
                       WHERE ssi.submission_id = s.id
                   ), 0.00) AS total_amount,
                   (
                       SELECT COUNT(*)
                       FROM sunat_submission_items ssi
                       WHERE ssi.submission_id = s.id
                   ) AS item_count
            FROM sunat_submissions s
            WHERE (:statusFilter = '' OR s.status = :statusFilter)
              AND (:kindFilter = '' OR s.kind = :kindFilter)
            ORDER BY s.created_at DESC, s.id DESC
            LIMIT 200
            """)
                .param("statusFilter", statusFilter)
                .param("kindFilter", kindFilter)
                .query()
                .listOfRows();
    }

    public Map<String, Object> getSummary() {
        List<Map<String, Object>> rows = jdbc.sql("""
            SELECT status, COUNT(*) AS cnt
            FROM sunat_submissions
            GROUP BY status
            """).query().listOfRows();

        long pending = 0, sent = 0, accepted = 0, observed = 0, rejected = 0;
        for (Map<String, Object> r : rows) {
            String st = String.valueOf(r.get("status"));
            long cnt = ((Number) r.get("cnt")).longValue();
            switch (st) {
                case "PENDING" -> pending = cnt;
                case "SENT" -> sent = cnt;
                case "ACCEPTED" -> accepted = cnt;
                case "OBSERVED" -> observed = cnt;
                case "REJECTED" -> rejected = cnt;
                default -> {}
            }
        }
        long total = pending + sent + accepted + observed + rejected;
        Map<String, Object> res = new HashMap<>();
        res.put("pending", pending);
        res.put("sent", sent);
        res.put("accepted", accepted);
        res.put("observed", observed);
        res.put("rejected", rejected);
        res.put("total", total);
        res.put("workerEnabled", workerEnabled);
        res.put("maxRetries", maxRetries);
        return res;
    }

    public List<Long> findEligiblePendingIds() {
        return jdbc.sql("""
            SELECT id
            FROM sunat_submissions
            WHERE status = 'PENDING'
              AND retry_count < :maxRetries
              AND (
                  last_sent_at IS NULL
                  OR last_sent_at <= now() - (POWER(2, LEAST(retry_count, 6)) * INTERVAL '15 seconds')
              )
            ORDER BY created_at ASC, id ASC
            LIMIT 20
            """)
                .param("maxRetries", maxRetries)
                .query(Long.class)
                .list();
    }

    public Map<String, Object> processSubmission(Long submissionId, boolean forceManual) {
        return requiresNewTx.execute(txStatus -> processSubmissionInternal(submissionId, forceManual, true));
    }

    private Map<String, Object> processSubmissionInternal(Long submissionId, boolean forceManual, boolean throwOnMissing) {
        Optional<Map<String, Object>> rowOpt = jdbc.sql("""
            SELECT id, branch_id, kind, reference_date, xml_filename, xml_hash, ticket,
                   cdr_code, cdr_description, status, retry_count
            FROM sunat_submissions
            WHERE id = :id
            FOR UPDATE SKIP LOCKED
            """)
                .param("id", submissionId)
                .query()
                .listOfRows()
                .stream()
                .findFirst();

        if (rowOpt.isEmpty()) {
            if (throwOnMissing) {
                throw new BusinessException("Envío SUNAT no encontrado o bloqueado en proceso concurrente: #" + submissionId);
            }
            return Map.of(
                    "id", submissionId,
                    "status", "LOCKED_SKIPPED",
                    "skipped", true
            );
        }

        Map<String, Object> sub = rowOpt.get();
        String currentStatus = String.valueOf(sub.get("status"));
        int currentRetries = sub.get("retry_count") != null ? ((Number) sub.get("retry_count")).intValue() : 0;

        if ("ACCEPTED".equals(currentStatus)) {
            return Map.of(
                    "id", submissionId,
                    "status", currentStatus,
                    "ticket", sub.get("ticket") != null ? sub.get("ticket") : "",
                    "cdrCode", sub.get("cdr_code") != null ? sub.get("cdr_code") : "0",
                    "cdrDescription", sub.get("cdr_description") != null ? sub.get("cdr_description") : "Ya aceptado",
                    "xmlHash", sub.get("xml_hash") != null ? sub.get("xml_hash") : "",
                    "retryCount", currentRetries
            );
        }

        if (!forceManual && !"PENDING".equals(currentStatus)) {
            return Map.of(
                    "id", submissionId,
                    "status", currentStatus,
                    "retryCount", currentRetries,
                    "skipped", true
            );
        }

        try {
            BillingGateway.SubmissionPayload payload = buildPayload(sub);
            BillingGateway.SubmissionResult result = billingGateway.sendSubmission(payload);

            int nextRetries = currentRetries + 1;
            jdbc.sql("""
                UPDATE sunat_submissions
                SET xml_hash = :hash,
                    ticket = :ticket,
                    cdr_code = :cdrCode,
                    cdr_description = :cdrDesc,
                    status = :status,
                    retry_count = :retries,
                    last_sent_at = now()
                WHERE id = :id
                """)
                    .param("hash", result.xmlHash())
                    .param("ticket", result.ticket())
                    .param("cdrCode", result.cdrCode())
                    .param("cdrDesc", result.cdrDescription())
                    .param("status", result.status())
                    .param("retries", nextRetries)
                    .param("id", submissionId)
                    .update();

            return Map.of(
                    "id", submissionId,
                    "status", result.status(),
                    "ticket", result.ticket(),
                    "cdrCode", result.cdrCode(),
                    "cdrDescription", result.cdrDescription(),
                    "xmlHash", result.xmlHash(),
                    "retryCount", nextRetries
            );
        } catch (Exception ex) {
            int nextRetries = currentRetries + 1;
            String fallbackStatus = nextRetries >= maxRetries ? "REJECTED" : "PENDING";
            String errMsg = ex.getMessage() != null ? ex.getMessage() : "Error de comunicación OSE/SUNAT";

            jdbc.sql("""
                UPDATE sunat_submissions
                SET cdr_code = 'ERR',
                    cdr_description = :errDesc,
                    status = :status,
                    retry_count = :retries,
                    last_sent_at = now()
                WHERE id = :id
                """)
                    .param("errDesc", errMsg)
                    .param("status", fallbackStatus)
                    .param("retries", nextRetries)
                    .param("id", submissionId)
                    .update();

            return Map.of(
                    "id", submissionId,
                    "status", fallbackStatus,
                    "cdrCode", "ERR",
                    "cdrDescription", errMsg,
                    "retryCount", nextRetries
            );
        }
    }

    public Map<String, Object> processAllPending(boolean forceManual) {
        List<Long> ids = forceManual
                ? jdbc.sql("""
                    SELECT id FROM sunat_submissions
                    WHERE status IN ('PENDING', 'SENT')
                    ORDER BY created_at ASC, id ASC
                    LIMIT 50
                    """).query(Long.class).list()
                : findEligiblePendingIds();

        int accepted = 0, observed = 0, rejected = 0;
        List<Map<String, Object>> results = new ArrayList<>();
        for (Long id : ids) {
            Map<String, Object> r = requiresNewTx.execute(txStatus -> processSubmissionInternal(id, forceManual, false));
            if (r == null || Boolean.TRUE.equals(r.get("skipped"))) {
                continue;
            }
            results.add(r);
            String st = String.valueOf(r.get("status"));
            if ("ACCEPTED".equals(st)) accepted++;
            else if ("OBSERVED".equals(st)) observed++;
            else if ("REJECTED".equals(st)) rejected++;
        }

        return Map.of(
                "processedCount", results.size(),
                "acceptedCount", accepted,
                "observedCount", observed,
                "rejectedCount", rejected,
                "results", results
        );
    }

    @Transactional
    public Map<String, Object> createDailySummary(LocalDate referenceDate, Long branchId) {
        LocalDate targetDate = referenceDate != null ? referenceDate : LocalDate.now();
        Long bId = branchId != null ? branchId : 1L;

        List<Long> boletaIds = jdbc.sql("""
            SELECT s.id
            FROM sales s
            WHERE s.branch_id = :bId
              AND s.doc_type = 'BOLETA'
              AND s.status = 'CONFIRMED'
              AND (s.created_at AT TIME ZONE 'America/Lima')::date = :refDate
              AND NOT EXISTS (
                  SELECT 1
                  FROM sunat_submission_items ssi
                  JOIN sunat_submissions ss ON ss.id = ssi.submission_id
                  WHERE ssi.sale_id = s.id
                    AND ss.kind = 'DAILY_SUMMARY'
                    AND ss.status IN ('PENDING', 'SENT', 'ACCEPTED')
              )
            ORDER BY s.id ASC
            """)
                .param("bId", bId)
                .param("refDate", targetDate)
                .query(Long.class)
                .list();

        if (boletaIds.isEmpty()) {
            throw new BusinessException("No existen Boletas pendientes de incluir en Resumen Diario para la fecha " + targetDate);
        }

        String branchRuc = jdbc.sql("SELECT TRIM(ruc) FROM branches WHERE id = :id")
                .param("id", bId)
                .query(String.class)
                .optional()
                .orElse("20600000001");

        String dateCompact = targetDate.format(DateTimeFormatter.BASIC_ISO_DATE);
        Integer seq = jdbc.sql("""
            SELECT COUNT(*) + 1
            FROM sunat_submissions
            WHERE branch_id = :bId AND kind = 'DAILY_SUMMARY' AND reference_date = :refDate
            """)
                .param("bId", bId)
                .param("refDate", targetDate)
                .query(Integer.class)
                .single();

        String xmlFilename = branchRuc + "-RC-" + dateCompact + "-" + String.format("%03d", seq) + ".xml";

        Long subId = jdbc.sql("""
            INSERT INTO sunat_submissions (branch_id, kind, reference_date, xml_filename, status)
            VALUES (:bId, 'DAILY_SUMMARY', :refDate, :xml, 'PENDING')
            RETURNING id
            """)
                .param("bId", bId)
                .param("refDate", targetDate)
                .param("xml", xmlFilename)
                .query(Long.class)
                .single();

        for (Long saleId : boletaIds) {
            jdbc.sql("""
                INSERT INTO sunat_submission_items (submission_id, sale_id, action)
                VALUES (:subId, :saleId, 'ADD')
                ON CONFLICT DO NOTHING
                """)
                    .param("subId", subId)
                    .param("saleId", saleId)
                    .update();
        }

        return Map.of(
                "submissionId", subId,
                "xmlFilename", xmlFilename,
                "boletaCount", boletaIds.size(),
                "referenceDate", targetDate.toString(),
                "status", "PENDING"
        );
    }

    @Transactional
    public Map<String, Object> createVoidCommunication(Long saleId, String reason, Long userId, String supervisorPin) {
        if (saleId == null) {
            throw new BusinessException("Debe especificar el ID del comprobante para Comunicación de Baja.");
        }
        Long authorizedBy = auditService.verifySupervisorPin(supervisorPin);
        Long effectiveUserId = userId != null ? userId : authorizedBy;

        Map<String, Object> sale = jdbc.sql("""
            SELECT s.id, s.branch_id, s.doc_type, s.series, s.number, (s.created_at AT TIME ZONE 'America/Lima')::date AS sale_date,
                   TRIM(b.ruc) AS branch_ruc
            FROM sales s
            JOIN branches b ON b.id = s.branch_id
            WHERE s.id = :id
            """)
                .param("id", saleId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Comprobante no encontrado: #" + saleId));

        String docType = String.valueOf(sale.get("doc_type"));
        if ("NOTA_VENTA".equals(docType)) {
            throw new BusinessException("Una Nota de Venta interna no requiere Comunicación de Baja ante SUNAT.");
        }

        Integer existingCount = jdbc.sql("""
            SELECT COUNT(*)
            FROM sunat_submission_items ssi
            JOIN sunat_submissions ss ON ss.id = ssi.submission_id
            WHERE ssi.sale_id = :saleId
              AND ss.kind = 'VOID_COMMUNICATION'
              AND ss.status IN ('PENDING', 'SENT', 'ACCEPTED')
            """)
                .param("saleId", saleId)
                .query(Integer.class)
                .single();

        if (existingCount != null && existingCount > 0) {
            throw new BusinessException("El comprobante ya cuenta con una Comunicación de Baja registrada ante SUNAT.");
        }

        Long branchId = ((Number) sale.get("branch_id")).longValue();
        String branchRuc = String.valueOf(sale.get("branch_ruc"));
        LocalDate refDate = ((java.sql.Date) sale.get("sale_date")).toLocalDate();
        String xmlFilename = branchRuc + "-RA-" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE) + "-" + saleId + ".xml";

        Long subId = jdbc.sql("""
            INSERT INTO sunat_submissions (branch_id, kind, reference_date, xml_filename, status)
            VALUES (:bId, 'VOID_COMMUNICATION', :refDate, :xml, 'PENDING')
            RETURNING id
            """)
                .param("bId", branchId)
                .param("refDate", refDate)
                .param("xml", xmlFilename)
                .query(Long.class)
                .single();

        jdbc.sql("""
            INSERT INTO sunat_submission_items (submission_id, sale_id, action)
            VALUES (:subId, :saleId, 'CANCEL')
            """)
                .param("subId", subId)
                .param("saleId", saleId)
                .update();

        String cleanReason = (reason == null || reason.isBlank()) ? "Anulación autorizada de comprobante" : reason.trim();
        auditService.recordAudit(
                effectiveUserId,
                authorizedBy,
                "SUNAT_VOID_COMMUNICATION",
                "sales",
                saleId,
                Map.of("docType", docType),
                Map.of("submissionId", subId, "xmlFilename", xmlFilename, "reason", cleanReason)
        );

        return Map.of(
                "submissionId", subId,
                "xmlFilename", xmlFilename,
                "saleId", saleId,
                "status", "PENDING"
        );
    }

    public Map<String, Object> getXmlPreview(Long submissionId) {
        Map<String, Object> sub = jdbc.sql("""
            SELECT id, branch_id, kind, reference_date, xml_filename, xml_hash, ticket, cdr_code, cdr_description, status
            FROM sunat_submissions
            WHERE id = :id
            """)
                .param("id", submissionId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Envío SUNAT no encontrado: #" + submissionId));

        BillingGateway.SubmissionPayload payload = buildPayload(sub);
        String xmlContent = xmlGenerator.generateXml(payload);
        String computedHash = xmlGenerator.computeSha256Base64(xmlContent);
        String storedHash = sub.get("xml_hash") != null ? String.valueOf(sub.get("xml_hash")) : computedHash;

        Map<String, Object> resp = new HashMap<>();
        resp.put("submissionId", submissionId);
        resp.put("xmlFilename", sub.get("xml_filename"));
        resp.put("xmlHash", storedHash);
        resp.put("status", sub.get("status"));
        resp.put("cdrCode", sub.get("cdr_code"));
        resp.put("cdrDescription", sub.get("cdr_description"));
        resp.put("xmlContent", xmlContent);
        return resp;
    }

    private BillingGateway.SubmissionPayload buildPayload(Map<String, Object> sub) {
        Long submissionId = ((Number) sub.get("id")).longValue();
        Long branchId = ((Number) sub.get("branch_id")).longValue();
        String kind = String.valueOf(sub.get("kind"));
        String xmlFilename = String.valueOf(sub.get("xml_filename"));
        LocalDate refDate = sub.get("reference_date") instanceof java.sql.Date d
                ? d.toLocalDate()
                : LocalDate.now();

        Map<String, Object> branch = jdbc.sql("""
            SELECT TRIM(ruc) AS ruc, name
            FROM branches
            WHERE id = :id
            """)
                .param("id", branchId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElse(Map.of("ruc", "20600000001", "name", "BOTICA CLINICA DEMO"));

        List<Map<String, Object>> sales = jdbc.sql("""
            SELECT s.id, s.doc_type, s.series, s.number,
                   s.taxable_amount, s.exempt_amount, s.unaffected_amount, s.igv_amount, s.total,
                   s.status, s.created_at, s.credit_note_reason,
                   TRIM(c.doc_type) AS customer_doc_type,
                   c.doc_number AS customer_doc_number,
                   c.full_name AS customer_name,
                   ref.doc_type AS reference_doc_type,
                   (TRIM(ref.series) || '-' || LPAD(ref.number::text, 8, '0')) AS reference_full_document
            FROM sunat_submission_items ssi
            JOIN sales s ON s.id = ssi.sale_id
            JOIN customers c ON c.id = s.customer_id
            LEFT JOIN sales ref ON ref.id = s.reference_sale_id
            WHERE ssi.submission_id = :subId
            ORDER BY s.id ASC
            """)
                .param("subId", submissionId)
                .query()
                .listOfRows();

        Map<Long, List<Map<String, Object>>> itemsMap = new HashMap<>();
        for (Map<String, Object> s : sales) {
            Long sId = ((Number) s.get("id")).longValue();
            List<Map<String, Object>> items = jdbc.sql("""
                SELECT si.id, si.unit_label, si.quantity_display, si.unit_price_incl_igv,
                       si.taxable_amount, si.igv_amount, si.line_total,
                       p.sku, p.name AS product_name
                FROM sale_items si
                JOIN products p ON p.id = si.product_id
                WHERE si.sale_id = :saleId
                ORDER BY si.id ASC
                """)
                    .param("saleId", sId)
                    .query()
                    .listOfRows();
            itemsMap.put(sId, items);
        }

        return new BillingGateway.SubmissionPayload(
                submissionId,
                kind,
                refDate,
                xmlFilename,
                String.valueOf(branch.get("ruc")),
                String.valueOf(branch.get("name")),
                sales,
                itemsMap
        );
    }
}
