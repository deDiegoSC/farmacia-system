package pe.farmacia.erp.modules.lookup;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import pe.farmacia.erp.common.BusinessException;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class DocumentLookupService {

    private static final Logger log = LoggerFactory.getLogger(DocumentLookupService.class);
    private static final Duration CACHE_TTL = Duration.ofHours(24);
    private static final int MAX_CACHE_ENTRIES = 500;
    private static final int[] RUC_WEIGHTS = {5, 4, 3, 2, 7, 6, 5, 4, 3, 2};

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;
    private final String provider;
    private final String apiToken;
    private final String customDniUrl;
    private final String customRucUrl;
    private final HttpClient httpClient;

    private record CacheEntry<T>(T value, Instant expiresAt) {
        boolean isValid() {
            return Instant.now().isBefore(expiresAt);
        }
    }

    private final ConcurrentHashMap<String, CacheEntry<DniLookupResult>> dniCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CacheEntry<RucLookupResult>> rucCache = new ConcurrentHashMap<>();

    public record DniLookupResult(
            String documentType,
            String documentNumber,
            String fullName,
            String firstNames,
            String paternalSurname,
            String maternalSurname,
            String source
    ) {}

    public record RucLookupResult(
            String documentType,
            String documentNumber,
            String businessName,
            String address,
            String status,
            String condition,
            String ubigeo,
            String department,
            String province,
            String district,
            String source
    ) {}

    public DocumentLookupService(
            JdbcClient jdbc,
            ObjectMapper objectMapper,
            @Value("${app.lookup.provider:apis_net_pe}") String provider,
            @Value("${app.lookup.token:}") String apiToken,
            @Value("${app.lookup.dni-url:}") String customDniUrl,
            @Value("${app.lookup.ruc-url:}") String customRucUrl
    ) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.provider = provider != null ? provider.trim().toLowerCase() : "apis_net_pe";
        this.apiToken = apiToken != null ? apiToken.trim() : "";
        this.customDniUrl = customDniUrl != null ? customDniUrl.trim() : "";
        this.customRucUrl = customRucUrl != null ? customRucUrl.trim() : "";
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    public DniLookupResult lookupDni(String rawDni) {
        String dni = rawDni == null ? "" : rawDni.trim();
        if (!dni.matches("^\\d{8}$")) {
            throw new BusinessException("El DNI debe tener exactamente 8 dígitos numéricos.");
        }

        CacheEntry<DniLookupResult> cached = dniCache.get(dni);
        if (cached != null && cached.isValid()) {
            return cached.value();
        }

        Optional<DniLookupResult> external = fetchExternalDni(dni);
        if (external.isPresent()) {
            cachePut(dniCache, dni, external.get());
            return external.get();
        }

        Optional<DniLookupResult> local = findLocalDni(dni);
        if (local.isPresent()) {
            return local.get();
        }

        throw new BusinessException("No se pudo consultar el DNI " + dni + " en RENIEC (verifique PERU_API_TOKEN o ingrese el nombre manualmente).");
    }

    public RucLookupResult lookupRuc(String rawRuc) {
        String ruc = rawRuc == null ? "" : rawRuc.trim();
        if (!isValidPeruvianRuc(ruc)) {
            throw new BusinessException("El RUC debe tener 11 dígitos válidos (dígito verificador SUNAT incorrecto).");
        }

        CacheEntry<RucLookupResult> cached = rucCache.get(ruc);
        if (cached != null && cached.isValid()) {
            return cached.value();
        }

        Optional<RucLookupResult> external = fetchExternalRuc(ruc);
        if (external.isPresent()) {
            cachePut(rucCache, ruc, external.get());
            return external.get();
        }

        Optional<RucLookupResult> local = findLocalRuc(ruc);
        if (local.isPresent()) {
            return local.get();
        }

        throw new BusinessException("No se pudo consultar el RUC " + ruc + " en SUNAT (verifique PERU_API_TOKEN o ingrese los datos manualmente).");
    }

    public static boolean isValidPeruvianRuc(String ruc) {
        if (ruc == null || !ruc.matches("^(10|15|16|17|20)\\d{9}$")) {
            return false;
        }
        int sum = 0;
        for (int i = 0; i < 10; i++) {
            sum += (ruc.charAt(i) - '0') * RUC_WEIGHTS[i];
        }
        int rem = sum % 11;
        int checkDigit = 11 - rem;
        if (checkDigit == 10) checkDigit = 0;
        else if (checkDigit == 11) checkDigit = 1;
        return checkDigit == (ruc.charAt(10) - '0');
    }

    private Optional<DniLookupResult> fetchExternalDni(String dni) {
        String url = resolveDniUrl(dni);
        try {
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .header("Accept", "application/json")
                    .GET();
            if (!apiToken.isBlank()) {
                req.header("Authorization", "Bearer " + apiToken);
            }
            HttpResponse<String> resp = httpClient.send(req.build(), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                DniLookupResult parsed = parseDniJson(dni, resp.body(), apiToken.isBlank() ? "apis.net.pe-v1" : provider);
                if (!parsed.fullName().isBlank()) {
                    return Optional.of(parsed);
                }
            } else {
                log.debug("DNI lookup HTTP {} para {}: {}", resp.statusCode(), url, resp.body());
            }
        } catch (Exception ex) {
            log.debug("Fallo consulta externa DNI {}: {}", dni, ex.getMessage());
        }
        return Optional.empty();
    }

    private Optional<RucLookupResult> fetchExternalRuc(String ruc) {
        String url = resolveRucUrl(ruc);
        try {
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .header("Accept", "application/json")
                    .GET();
            if (!apiToken.isBlank()) {
                req.header("Authorization", "Bearer " + apiToken);
            }
            HttpResponse<String> resp = httpClient.send(req.build(), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                RucLookupResult parsed = parseRucJson(ruc, resp.body(), apiToken.isBlank() ? "apis.net.pe-v1" : provider);
                if (!parsed.businessName().isBlank()) {
                    return Optional.of(parsed);
                }
            } else {
                log.debug("RUC lookup HTTP {} para {}: {}", resp.statusCode(), url, resp.body());
            }
        } catch (Exception ex) {
            log.debug("Fallo consulta externa RUC {}: {}", ruc, ex.getMessage());
        }
        return Optional.empty();
    }

    private String resolveDniUrl(String dni) {
        if (!customDniUrl.isBlank()) {
            return customDniUrl.replace("{numero}", dni);
        }
        if (apiToken.isBlank()) {
            return "https://api.apis.net.pe/v1/dni?numero=" + dni;
        }
        if ("decolecta".equals(provider)) {
            return "https://api.decolecta.com/v1/reniec/dni?numero=" + dni;
        }
        return "https://api.apis.net.pe/v2/reniec/dni?numero=" + dni;
    }

    private String resolveRucUrl(String ruc) {
        if (!customRucUrl.isBlank()) {
            return customRucUrl.replace("{numero}", ruc);
        }
        if (apiToken.isBlank()) {
            return "https://api.apis.net.pe/v1/ruc?numero=" + ruc;
        }
        if ("decolecta".equals(provider)) {
            return "https://api.decolecta.com/v1/sunat/ruc?numero=" + ruc;
        }
        return "https://api.apis.net.pe/v2/sunat/ruc/full?numero=" + ruc;
    }

    DniLookupResult parseDniJson(String dni, String json, String source) {
        try {
            JsonNode root = objectMapper.readTree(json);
            String first = firstNonBlank(root, "nombres", "first_name");
            String paternal = firstNonBlank(root, "apellidoPaterno", "first_last_name");
            String maternal = firstNonBlank(root, "apellidoMaterno", "second_last_name");
            String full = firstNonBlank(root, "nombreCompleto", "full_name", "nombre");
            if (full.isBlank()) {
                full = String.join(" ",
                        List.of(first, paternal, maternal).stream().filter(s -> !s.isBlank()).toList());
            }
            return new DniLookupResult("1", dni, full.trim(), first, paternal, maternal, source);
        } catch (Exception ex) {
            throw new BusinessException("Respuesta inválida del proveedor RENIEC: " + ex.getMessage());
        }
    }

    RucLookupResult parseRucJson(String ruc, String json, String source) {
        try {
            JsonNode root = objectMapper.readTree(json);
            String business = firstNonBlank(root, "razonSocial", "razon_social", "nombre");
            String address = firstNonBlank(root, "direccionCompleta", "direccion");
            String status = firstNonBlank(root, "estado");
            String condition = firstNonBlank(root, "condicion");
            String ubigeo = firstNonBlank(root, "ubigeo");
            String department = firstNonBlank(root, "departamento");
            String province = firstNonBlank(root, "provincia");
            String district = firstNonBlank(root, "distrito");
            return new RucLookupResult(
                    "6", ruc, business, address, status, condition,
                    ubigeo, department, province, district, source
            );
        } catch (Exception ex) {
            throw new BusinessException("Respuesta inválida del proveedor SUNAT: " + ex.getMessage());
        }
    }

    private Optional<DniLookupResult> findLocalDni(String dni) {
        Optional<Map<String, Object>> userRow = jdbc.sql("""
            SELECT full_name FROM users WHERE dni = :dni AND full_name IS NOT NULL LIMIT 1
            """).param("dni", dni).query().listOfRows().stream().findFirst();
        if (userRow.isPresent()) {
            String full = String.valueOf(userRow.get().get("full_name")).trim();
            if (!full.isBlank()) {
                return Optional.of(new DniLookupResult("1", dni, full, "", "", "", "local-db"));
            }
        }
        Optional<Map<String, Object>> custRow = jdbc.sql("""
            SELECT full_name FROM customers WHERE doc_type = '1' AND doc_number = :dni LIMIT 1
            """).param("dni", dni).query().listOfRows().stream().findFirst();
        if (custRow.isPresent()) {
            String full = String.valueOf(custRow.get().get("full_name")).trim();
            if (!full.isBlank()) {
                return Optional.of(new DniLookupResult("1", dni, full, "", "", "", "local-db"));
            }
        }
        return Optional.empty();
    }

    private Optional<RucLookupResult> findLocalRuc(String ruc) {
        Optional<Map<String, Object>> supRow = jdbc.sql("""
            SELECT business_name, COALESCE(address, '') AS address
            FROM suppliers WHERE ruc = :ruc LIMIT 1
            """).param("ruc", ruc).query().listOfRows().stream().findFirst();
        if (supRow.isPresent()) {
            String name = String.valueOf(supRow.get().get("business_name")).trim();
            String addr = String.valueOf(supRow.get().get("address")).trim();
            if (!name.isBlank()) {
                return Optional.of(new RucLookupResult(
                        "6", ruc, name, addr, "ACTIVO", "HABIDO", "", "", "", "", "local-db"));
            }
        }
        Optional<Map<String, Object>> custRow = jdbc.sql("""
            SELECT full_name, COALESCE(address, '') AS address
            FROM customers WHERE doc_type = '6' AND doc_number = :ruc LIMIT 1
            """).param("ruc", ruc).query().listOfRows().stream().findFirst();
        if (custRow.isPresent()) {
            String name = String.valueOf(custRow.get().get("full_name")).trim();
            String addr = String.valueOf(custRow.get().get("address")).trim();
            if (!name.isBlank()) {
                return Optional.of(new RucLookupResult(
                        "6", ruc, name, addr, "ACTIVO", "HABIDO", "", "", "", "", "local-db"));
            }
        }
        return Optional.empty();
    }

    private static String firstNonBlank(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode child = node.get(field);
            if (child != null && !child.isNull()) {
                String text = child.asText("").trim();
                if (!text.isBlank() && !"-".equals(text)) {
                    return text;
                }
            }
        }
        return "";
    }

    private <T> void cachePut(ConcurrentHashMap<String, CacheEntry<T>> map, String key, T val) {
        if (map.size() >= MAX_CACHE_ENTRIES) {
            map.clear();
        }
        map.put(key, new CacheEntry<>(val, Instant.now().plus(CACHE_TTL)));
    }
}
