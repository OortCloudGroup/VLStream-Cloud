package com.ruoyi.vlstream.test.vlstream.compute.billing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.vlstream.test.vlstream.compute.ComputePlatformAuthorization;
import org.springframework.stereotype.Component;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Documented billing adapter. User self and merchant operations retain separate verified identities. */
@Component
public class NewApiBillingClient implements ExternalBillingGateway {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(NewApiBillingClient.class);
    private final ExternalBillingProperties properties;
    private final ObjectMapper json;

    public NewApiBillingClient(ExternalBillingProperties properties, ObjectMapper json) {
        this.properties = properties; this.json = json;
    }

    /** Non-secret merchant binding for administrative evidence import. */
    public boolean servesMerchant(String merchantId) {
        return properties.hasMerchantConfiguration() && merchantId != null && merchantId.equals(properties.getMerchantId());
    }

    public boolean servesOrigin(String acceptedSnapshot, String merchantId) {
        return servesMerchant(merchantId) && BillingLedgerOrigin.matches(acceptedSnapshot, merchantId, properties);
    }

    @Override public boolean supportsAtomicCapture() { return properties.hasMerchantConfiguration(); }
    @Override public Result capture(String originalKey, String immutableBody) {
        JsonNode body = checkedWrite(originalKey, immutableBody);
        exactId(body.get("hold_id")); // This boundary never falls back to an available-balance charge.
        exactId(body.get("user_id"));
        ExactQuota.integer(BillingSnapshot.required(body, "charge_quota"), true);
        if (!"GPU_COMPUTE".equals(text(body, "business_type"))) throw new IllegalArgumentException("Invalid capture business type");
        text(body, "merchant_charge_id"); text(body, "usage_session_id"); text(body, "conversion_version");
        return operationReply(post("/api/v1/external-billing/charges", merchantKey(), originalKey, immutableBody), false);
    }

    @Override public Result createHold(String originalKey, String immutableBody) {
        JsonNode body = checkedWrite(originalKey, immutableBody);
        requireSame(body, FundingContracts.hold(text(body, "merchant_id"), text(body, "merchant_hold_id"),
            exactId(body.get("user_id")), text(body, "hold_quota"), text(body, "expires_at"), text(body, "reason")));
        return fundingReply(post("/api/v1/external-billing/holds", merchantKey(), originalKey, immutableBody), "HOLD", null);
    }

    @Override public Result topupHold(String holdId, String originalKey, String immutableBody) {
        ExactQuota.integer(holdId, true);
        JsonNode body = checkedWrite(originalKey, immutableBody);
        requireSame(body, FundingContracts.topup(text(body, "merchant_id"), text(body, "merchant_topup_id"),
            exactId(body.get("user_id")), text(body, "topup_quota"), text(body, "reason")));
        return fundingReply(post("/api/v1/external-billing/holds/" + holdId + "/topup", merchantKey(), originalKey, immutableBody), "TOPUP", holdId);
    }

    @Override public Result releaseHold(String holdId, String originalKey, String immutableBody) {
        ExactQuota.integer(holdId, true);
        JsonNode body = checkedWrite(originalKey, immutableBody);
        requireSame(body, FundingContracts.release(text(body, "merchant_id"), text(body, "merchant_release_id"),
            exactId(body.get("user_id")), text(body, "release_quota")));
        return fundingReply(post("/api/v1/external-billing/holds/" + holdId + "/release", merchantKey(), originalKey, immutableBody), "RELEASE", holdId);
    }

    @Override public Result refund(String chargeId, String originalKey, String immutableBody) {
        ExactQuota.integer(chargeId, true);
        JsonNode body = checkedWrite(originalKey, immutableBody);
        text(body, "merchant_refund_id");
        ExactQuota.integer(text(body, "original_ledger_entry_id"), true);
        ExactQuota.integer(text(body, "refund_quota"), true);
        text(body, "reason_code");
        if (body.size() != 5) throw new IllegalArgumentException("Unexpected refund request fields");
        return operationReply(post("/api/v1/external-billing/charges/" + chargeId + "/refunds", merchantKey(), originalKey, immutableBody), true);
    }

    @Override public Result holdById(String holdId) {
        ExactQuota.integer(holdId, true);
        return fundingReply(read("/api/v1/external-billing/holds/" + holdId, merchantKey()), "DETAIL", holdId);
    }

    @Override public Result holdByReference(String reference) {
        Result result = fundingReply(read("/api/v1/external-billing/holds/by-reference/" + segment(reference), merchantKey()), "DETAIL", null);
        if (result.status == Status.SUCCEEDED && !reference.equals(result.charge.path("merchant_hold_id").asText()))
            return new Result(Status.CONFLICT, "HOLD_REFERENCE_MISMATCH", null);
        return result;
    }

    @Override public Result holdOperation(String operation, String businessReference) {
        if (!("HOLD".equals(operation) || "TOPUP".equals(operation) || "RELEASE".equals(operation)))
            throw new IllegalArgumentException("Invalid hold operation type");
        Reply reply = read("/api/v1/external-billing/hold-operations/" + operation + "/" + segment(businessReference), merchantKey());
        Result failure = failure(reply);
        if (failure != null) return failure;
        if (reply.status != 200 || failed(reply.body)) return Result.of(Status.UNKNOWN);
        try {
            JsonNode evidence = data(reply.body);
            String status = evidence.path("status").asText();
            if ("PROCESSING".equals(status)) return new Result(Status.PROCESSING, "", evidence);
            if ("REJECTED".equals(status) && evidence.path("error_code").isTextual()
                && evidence.path("error_code").asText().matches("[A-Z][A-Z0-9_]{0,63}"))
                return new Result(Status.REJECTED, evidence.path("error_code").asText(), evidence);
            // A minimal successful lookup proves neither the amount nor this original POST.
            // Preserve its identity fields for the recovery service's independent joint checks.
            if ("SUCCEEDED".equals(status)) return new Result(Status.UNKNOWN, "HOLD_OPERATION_RESPONSE_UNSPECIFIED", evidence);
        } catch (IllegalArgumentException e) { return Result.of(Status.UNKNOWN); }
        return new Result(Status.UNKNOWN, "HOLD_OPERATION_RESPONSE_UNSPECIFIED", null);
    }

    private Result fundingReply(Reply reply, String kind, String expectedHoldId) {
        Result failure = failure(reply);
        if (failure != null) return failure;
        if (reply.status != 200 || failed(reply.body)) return Result.of(Status.UNKNOWN);
        try {
            JsonNode data = data(reply.body);
            String actualHoldId;
            if ("DETAIL".equals(kind)) actualHoldId = FundingContracts.holdDetail(data).holdId;
            else if ("TOPUP".equals(kind)) actualHoldId = FundingContracts.topupReceipt(data).holdId;
            else if ("RELEASE".equals(kind)) actualHoldId = FundingContracts.releaseResult(data).holdId;
            else actualHoldId = FundingContracts.holdReceipt(data).holdId;
            if (expectedHoldId != null && !expectedHoldId.equals(actualHoldId))
                return new Result(Status.CONFLICT, "HOLD_MISMATCH", null);
            return new Result(Status.SUCCEEDED, "", data);
        } catch (IllegalArgumentException e) { return Result.of(Status.UNKNOWN); }
    }

    private Result operationReply(Reply reply, boolean refund) {
        Result failure = failure(reply);
        if (failure != null) return failure;
        if (reply.status != 200 || failed(reply.body)) return Result.of(Status.UNKNOWN);
        JsonNode body;
        try { body = data(reply.body); } catch (IllegalArgumentException e) { return Result.of(Status.UNKNOWN); }
        String status = body.path("status").asText();
        if ("SUCCEEDED".equals(status)) {
            try {
                exactId(body.get("operation_id")); exactId(body.get(refund ? "refund_id" : "charge_id")); exactId(body.get("ledger_entry_id"));
                ExactQuota.integer(text(body, refund ? "refunded_quota" : "charged_quota"), true);
                ExactQuota.integer(text(body, "available_quota"), false);
                JsonNode version = body.get("balance_version");
                if (version == null || (!version.isTextual() && !version.isIntegralNumber())) return Result.of(Status.UNKNOWN);
                ExactQuota.integer(version.asText(), false);
                return new Result(Status.SUCCEEDED, "", body);
            } catch (IllegalArgumentException e) { return Result.of(Status.UNKNOWN); }
        }
        if ("PROCESSING".equals(status)) return Result.of(Status.PROCESSING);
        if ("REJECTED".equals(status) && !body.path("error_code").asText().isEmpty())
            return new Result(Status.REJECTED, body.path("error_code").asText(), body);
        return Result.of(Status.UNKNOWN);
    }

    private Result failure(Reply reply) {
        String code = reply.body.path("error").asText();
        if (code.isEmpty()) code = reply.body.path("error_code").asText();
        if (reply.status >= 500 || reply.status < 200 || (reply.status >= 300 && reply.status < 400)) return Result.of(Status.UNKNOWN);
        if (reply.status == 409) return new Result(Status.CONFLICT,
            "BUSINESS_REFERENCE_CONFLICT".equals(code) ? code : "IDEMPOTENCY_CONFLICT".equals(code) ? code : "CONFLICT", null);
        if ((reply.status == 400 || reply.status == 403 || reply.status == 422)
            && ("HOLD_MISMATCH".equals(code) || "HOLD_EXPIRED".equals(code) || "INVALID_REQUEST".equals(code)
                || "INSUFFICIENT_HELD_QUOTA".equals(code) || "INSUFFICIENT_AVAILABLE_QUOTA".equals(code)
                || "REFUND_EXCEEDED".equals(code) || "USER_NOT_FOUND".equals(code)))
            return new Result(Status.REJECTED, code, null);
        if (reply.status == 401 || reply.status == 403) return new Result(Status.NOT_AUTHORIZED, "NOT_AUTHORIZED", null);
        return reply.status == 200 ? null : Result.of(Status.UNKNOWN);
    }

    private JsonNode checkedWrite(String key, String body) {
        requireMerchantConfiguration();
        if (key == null || !key.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")) throw new IllegalArgumentException("Invalid billing operation key");
        try {
            JsonNode parsed = json.readTree(body);
            if (parsed == null || !parsed.isObject() || properties.getMerchantId() == null
                || !properties.getMerchantId().equals(text(parsed, "merchant_id")))
                throw new IllegalArgumentException("Billing merchant mismatch");
            return parsed;
        } catch (java.io.IOException e) { throw new IllegalArgumentException("Invalid billing request JSON"); }
    }

    private void requireSame(JsonNode actual, JsonNode expected) {
        try {
            if (!actual.equals(json.readTree(expected.toString()))) throw new IllegalArgumentException("Unexpected funding request fields");
        } catch (java.io.IOException e) { throw new IllegalArgumentException("Invalid funding request fields"); }
    }
    private static String text(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || !value.isTextual()) throw new IllegalArgumentException("Billing string field required");
        return value.textValue();
    }
    private static String exactId(JsonNode value) {
        if (value == null || (!value.isTextual() && !value.isIntegralNumber())) throw new IllegalArgumentException("Exact billing id required");
        return ExactQuota.integer(value.asText(), true).toString();
    }
    private static JsonNode data(JsonNode body) {
        if (body == null || !body.isObject()) throw new IllegalArgumentException("Billing object required");
        if (body.has("error") || (body.has("error_code") && (!body.get("error_code").isTextual()
            || (!body.path("error_code").asText().isEmpty() && !"REJECTED".equals(body.path("status").asText())))))
            throw new IllegalArgumentException("Billing error response");
        if (!body.has("success")) return body;
        if (!body.get("success").isBoolean() || !body.get("success").booleanValue() || !body.path("data").isObject())
            throw new IllegalArgumentException("Billing success envelope invalid");
        return data(body.get("data"));
    }
    public JsonNode config() { return read("/api/v1/external-billing/config", merchantKey()).body; }

    /** Request-private verified gateway identity; deliberately has no bean getters or secret-bearing toString. */
    public static final class SelfAuthorization {
        private final String actorId, localTenant, platformUser, platformTenant;
        private final String proof, requestType, appId, secretKey;

        public SelfAuthorization(ComputePlatformAuthorization.Context actor, String proof,
                                 String requestType, String appId, String secretKey) {
            if (actor == null || !actor.isAuthorized()) throw new IllegalArgumentException("Verified platform identity required");
            this.actorId = headerValue(actor.getVlsUserId()); this.localTenant = headerValue(actor.getVlsTenantId());
            this.platformUser = headerValue(actor.getPlatformUserId()); this.platformTenant = headerValue(actor.getPlatformTenantId());
            this.proof = headerValue(proof); this.requestType = headerValue(requestType);
            this.appId = headerValue(appId); this.secretKey = headerValue(secretKey);
        }

        private boolean matches(ComputePlatformAuthorization.Context actor) {
            return actor != null && actor.isAuthorized() && Objects.equals(actorId, actor.getVlsUserId())
                && Objects.equals(localTenant, actor.getVlsTenantId()) && Objects.equals(platformUser, actor.getPlatformUserId())
                && Objects.equals(platformTenant, actor.getPlatformTenantId());
        }

        private Map<String,String> headers() {
            Map<String,String> headers = new LinkedHashMap<>();
            // NewAPI UserAuth consumes the user's SSO Bearer (implementation plan §1.4).
            // Gateway context is still the exact independently verified request context.
            headers.put("Authorization", "Bearer " + proof);
            headers.put("accesstoken", proof); headers.put("tenantid", platformTenant);
            headers.put("requesttype", requestType); headers.put("appid", appId); headers.put("secretkey", secretKey);
            return headers;
        }

        private static String headerValue(String value) {
            if (value == null || value.trim().isEmpty()) throw new IllegalArgumentException("Verified gateway identity incomplete");
            for (int i=0;i<value.length();i++) if (value.charAt(i)<32 || value.charAt(i)==127)
                throw new IllegalArgumentException("Invalid verified gateway identity");
            return value;
        }
    }

    /** Uses only the same SSO proof and gateway context already verified for this actor. */
    public BillingPayer resolveSelf(ComputePlatformAuthorization.Context actor, SelfAuthorization authorization) {
        requireIdentityConfiguration();
        if (authorization == null || !authorization.matches(actor)) throw new IllegalArgumentException("Verified self identity changed");
        Reply result = readSelf(authorization);
        if (result.status != 200 || !result.body.path("success").isBoolean() || !result.body.path("success").booleanValue()
            || !result.body.path("data").isObject()) throw new IllegalArgumentException("Authoritative user lookup unavailable [http="+result.status
                +", successType="+result.body.path("success").getNodeType()
                +", success="+(result.body.path("success").isBoolean()?String.valueOf(result.body.path("success").booleanValue()):"UNKNOWN")
                +", dataType="+result.body.path("data").getNodeType()+", reason="+selfFailureCategory(result.body)
                +(result.transportFailure==null?"":", transport="+result.transportFailure)
                +", upstream="+safeSelfFailureText(result.body,authorization)+"]");
        return BillingPayer.fromVerifiedSelf(actor, result.body);
    }

    /** Classifies upstream failures without returning an upstream message or credential. */
    private static String selfFailureCategory(JsonNode body) {
        if (body.path("success").isBoolean() && body.path("success").booleanValue()) return "INVALID_SELF_SHAPE";
        String message = body.path("message").asText("").toLowerCase(java.util.Locale.ROOT);
        if (message.contains("not logged in") || message.contains("未登录")) return "LOGIN_REQUIRED";
        if (message.contains("token") || message.contains("令牌") || message.contains("鉴权")
            || message.contains("认证") || message.contains("appid") || message.contains("secretkey")) return "IDENTITY_REJECTED";
        return "UPSTREAM_REJECTED_OR_UNSPECIFIED";
    }

    private String safeSelfFailureText(JsonNode body, SelfAuthorization authorization) {
        String message = body.path("message").isTextual() ? body.path("message").textValue() : "UNSPECIFIED";
        for (String secret : new String[]{authorization.proof, authorization.secretKey, properties.getApiKey()}) {
            if (secret != null && !secret.isEmpty()) message = message.replace(secret, "[REDACTED]");
        }
        message = message.replaceAll("[\\p{Cntrl}]", " ")
            .replaceAll("(?i)https?://\\S+", "[URL]")
            .replaceAll("[A-Za-z0-9_./+=:-]{20,}", "[REDACTED]");
        return message.length() > 200 ? message.substring(0, 200) : message;
    }

    @Override public Result byKey(String key) { return query("/operations/by-key/" + segment(key), false); }
    @Override public Result byReference(String reference) { return query("/charges/by-reference/" + segment(reference), true); }
    @Override public Result ledger(long fromSecond, long toSecond, String cursor) {
        if (fromSecond < 0 || toSecond <= fromSecond) throw new IllegalArgumentException("Invalid ledger window");
        Reply reply = read("/api/v1/external-billing/ledger?from=" + fromSecond + "&to=" + toSecond + "&limit=100" + (cursor == null ? "" : "&cursor=" + segment(cursor)), merchantKey());
        if (reply.status == 401 || reply.status == 403) return Result.of(Status.NOT_AUTHORIZED);
        if (reply.status != 200 || failed(reply.body) || !reply.body.path("entries").isArray() || !reply.body.path("has_more").isBoolean()) return Result.of(Status.UNKNOWN);
        return new Result(Status.SUCCEEDED, "", reply.body);
    }

    @Override public Result balance(String verifiedUserId) {
        ExactQuota.integer(verifiedUserId, true);
        Reply reply = read("/api/v1/external-billing/users/" + verifiedUserId + "/balance", merchantKey());
        if (reply.status == 401 || reply.status == 403) return new Result(Status.NOT_AUTHORIZED,
            reply.status == 403 && "NOT_AUTHORIZED".equals(reply.body.path("error").asText())
                ? "USER_GRANT_REQUIRED" : "MERCHANT_AUTHENTICATION_FAILED", null);
        if (reply.status != 200 || failed(reply.body)) return Result.of(Status.UNKNOWN);
        try {
            if (!verifiedUserId.equals(reply.body.path("user_id").asText())) return Result.of(Status.UNKNOWN);
            java.math.BigInteger balance = ExactQuota.integer(BillingSnapshot.required(reply.body, "balance_quota"), false);
            java.math.BigInteger held = ExactQuota.integer(BillingSnapshot.required(reply.body, "held_quota"), false);
            java.math.BigInteger available = ExactQuota.integer(BillingSnapshot.required(reply.body, "available_quota"), false);
            if (!balance.subtract(held).equals(available)) return Result.of(Status.UNKNOWN);
            return new Result(Status.SUCCEEDED, "", reply.body);
        } catch (IllegalArgumentException e) { return Result.of(Status.UNKNOWN); }
    }

    private Result query(String path, boolean chargeDetail) {
        Reply reply = read("/api/v1/external-billing" + path, merchantKey());
        if (reply.status == 401 || reply.status == 403) return Result.of(Status.NOT_AUTHORIZED);
        if (reply.status == 409) return Result.of(Status.CONFLICT);
        String error = reply.body.path("error").asText();
        if (reply.status == 404 && ("NOT_FOUND".equals(error) || "CHARGE_NOT_FOUND".equals(error) || "OPERATION_NOT_FOUND".equals(error))) return Result.of(Status.NOT_FOUND);
        if (reply.status != 200 || failed(reply.body)) return Result.of(Status.UNKNOWN);
        String status = reply.body.path("status").asText();
        if ("SUCCEEDED".equals(status)) return new Result(Status.SUCCEEDED, "", reply.body);
        if (!chargeDetail && "PROCESSING".equals(status)) return Result.of(Status.PROCESSING);
        if (!chargeDetail && "REJECTED".equals(status) && !reply.body.path("error_code").asText().isEmpty())
            return new Result(Status.REJECTED, reply.body.path("error_code").asText(), reply.body);
        return Result.of(Status.UNKNOWN);
    }

    private boolean failed(JsonNode body) { return body.has("success") && (!body.path("success").isBoolean() || !body.path("success").booleanValue()); }
    private String merchantKey() {
        requireMerchantConfiguration();
        return properties.getApiKey();
    }
    private static String segment(String value) {
        if (value == null || value.length() > 200 || value.trim().isEmpty()) throw new IllegalArgumentException("Invalid billing reference");
        try { return URLEncoder.encode(value, "UTF-8").replace("+", "%20"); }
        catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException("UTF-8 unavailable"); }
    }
    protected static final class Reply {
        final int status; final JsonNode body; final String transportFailure;
        protected Reply(int status, JsonNode body) { this(status,body,null); }
        private Reply(int status, JsonNode body,String transportFailure) { this.status=status;this.body=body;this.transportFailure=transportFailure; }
    }
    protected Reply read(String path, String bearer) {
        return request("GET", path, bearer, null, null);
    }
    public static final String WALLET_PATH = "/vlsCompute/platform-wallet/self";

    /** Only a verified user's own SSO proof goes to the fixed WorkUp host. */
    public ComputeBillingAccountService.Account workUpAccount(ComputePlatformAuthorization.Context actor,
                                                               SelfAuthorization authorization, BillingPayer payer) {
        if (!properties.workUpMerchant() || authorization == null || !authorization.matches(actor)
            || payer == null || !payer.actorId.equals(actor.getVlsUserId()) || !payer.tenantId.equals(actor.getVlsTenantId())
            || !payer.platformSubject.equals(actor.getPlatformUserId()))
            throw new IllegalStateException("BILLING_IDENTITY_CHANGED");
        Map<String, String> headers = authorization.headers();
        headers.remove("Authorization");
        Reply reply = request("POST", WALLET_PATH, headers, null, null, true);
        if (reply.status == 403 && "USER_GRANT_REQUIRED".equals(reply.body.path("error").asText()))
            throw new IllegalStateException("BILLING_NOT_AUTHORIZED");
        if (reply.status != 200) throw new IllegalStateException("BILLING_BALANCE_UNCONFIRMED");
        return ComputeBillingAccountService.fromWorkUp(payer, reply.body);
    }

    protected Reply readSelf(SelfAuthorization authorization) {
        if (authorization == null) throw new IllegalArgumentException("Verified self identity required");
        return request("GET", "/api/user/self", authorization.headers(), null, null, true);
    }
    /** Explicit user consent only. Missing first-use grants may be created; existing grants are never widened or restored. */
    public void acceptBillingPermissions(ComputePlatformAuthorization.Context actor, SelfAuthorization authorization,
                                         BillingPayer expectedPayer) {
        // The grant endpoint authenticates the user, never the merchant.
        if (!properties.workUpMerchant()) requireMerchantConfiguration();
        BillingPayer current = resolveSelf(actor, authorization);
        if (expectedPayer == null || !Objects.equals(current.userId, expectedPayer.userId)
            || !Objects.equals(current.actorId, expectedPayer.actorId) || !Objects.equals(current.tenantId, expectedPayer.tenantId)
            || !Objects.equals(current.platformSubject, expectedPayer.platformSubject))
            throw new IllegalStateException("BILLING_IDENTITY_CHANGED");
        if (hasExistingGrant(readUserGrants(authorization), current.userId, "LOOKUP")) return;
        com.fasterxml.jackson.databind.node.ObjectNode consent = json.createObjectNode();
        consent.put("merchant_id", properties.getMerchantId());
        consent.putArray("scopes").add("QUERY_BALANCE").add("CHARGE_GPU");
        Reply created = postUserGrant(authorization, consent.toString());
        if (created.status != 200 || !created.body.path("success").isBoolean() || !created.body.path("success").booleanValue())
            throw grantFailure("CREATE", created, "REJECTED");
        Reply confirmed = readUserGrants(authorization);
        if (!hasExistingGrant(confirmed, current.userId, "VERIFY"))
            throw grantFailure("VERIFY", confirmed, "NOT_FOUND");
    }
    private IllegalStateException grantFailure(String stage, Reply reply, String reason) {
        // Only log fixed categories. Upstream errors can contain user details or credentials.
        String message = reply.body.path("message").asText("");
        if ("tenant scope required".equals(message) || "tenant scope denied".equals(message)) reason = "TENANT_SCOPE";
        boolean merchantMissing = "CREATE".equals(stage) && reply.status == 400 && "merchant not found".equals(message);
        if (merchantMissing) reason = "MERCHANT_NOT_FOUND";
        LOG.warn("NewAPI billing grant failed stage={} httpStatus={} reason={} dataType={} transport={}",
            stage, reply.status, reason, reply.body.path("data").getNodeType(), reply.transportFailure);
        return new IllegalStateException(merchantMissing ? "BILLING_MERCHANT_NOT_FOUND" : "BILLING_GRANT_" + stage + "_FAILED");
    }
    private boolean hasExistingGrant(Reply reply, String userId, String stage) {
        if (reply.status != 200 || !reply.body.path("success").isBoolean() || !reply.body.path("success").booleanValue()
            || !reply.body.path("data").isArray()) throw grantFailure(stage, reply, "INVALID_RESPONSE");
        JsonNode found = null;
        for (JsonNode grant : reply.body.path("data")) {
            if (!grant.isObject() || !userId.equals(grant.path("user_id").asText()) || !grant.path("merchant_id").isTextual())
                throw grantFailure(stage, reply, "INVALID_OWNER_OR_MERCHANT");
            if (!properties.getMerchantId().equals(grant.path("merchant_id").asText())) continue;
            if (found != null) throw grantFailure(stage, reply, "DUPLICATE");
            found = grant;
        }
        if (found == null) return false;
        if ("REVOKED".equals(found.path("status").asText())) throw new IllegalStateException("BILLING_GRANT_REVOKED");
        if (!"ACTIVE".equals(found.path("status").asText())) throw grantFailure(stage, reply, "UNKNOWN_STATUS");
        java.util.Set<String> scopes = new java.util.HashSet<>();
        JsonNode raw = found.path("scopes");
        if (raw.isArray()) {
            for (JsonNode scope : raw) if (scope.isTextual()) scopes.add(scope.textValue());
        } else if (raw.isTextual()) {
            // Deployed API serializes the list as [QUERY_BALANCE,CHARGE_GPU]; older versions use JSON strings.
            String value = raw.textValue().trim();
            if (value.startsWith("[") && value.endsWith("]")) value = value.substring(1,value.length()-1);
            for (String scope : value.split(",")) scopes.add(scope.trim().replaceAll("^\"|\"$", ""));
        }
        if (!scopes.contains("QUERY_BALANCE") || !scopes.contains("CHARGE_GPU"))
            throw new IllegalStateException("BILLING_GRANT_SCOPES_MISSING");
        return true;
    }
    protected Reply readUserGrants(SelfAuthorization authorization) {
        return request("GET", "/api/user/external-billing/authorizations", authorization.headers(), null, null, true);
    }
    protected Reply postUserGrant(SelfAuthorization authorization, String body) {
        return request("POST", "/api/user/external-billing/authorizations", authorization.headers(), null, body, true);
    }
    protected Reply post(String path, String bearer, String key, String body) {
        return request("POST", path, bearer, key, body);
    }
    private Reply request(String method, String path, String bearer, String key, String requestBody) {
        requireMerchantConfiguration();
        if (bearer == null || bearer.trim().isEmpty()) throw new IllegalStateException("Billing identity unavailable");
        Map<String,String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Bearer " + bearer);
        return request(method, path, headers, key, requestBody, false);
    }
    private Reply request(String method, String path, Map<String,String> headers, String key, String requestBody, boolean selfIdentity) {
        boolean wallet = selfIdentity && properties.workUpMerchant() && "POST".equals(method)
            && WALLET_PATH.equals(path) && requestBody == null;
        if (selfIdentity) {
            boolean selfRead = "GET".equals(method) && "/api/user/self".equals(path) && requestBody == null;
            boolean grantRequest = "/api/user/external-billing/authorizations".equals(path)
                && (("GET".equals(method) && requestBody == null) || ("POST".equals(method) && requestBody != null));
            if (key != null || !(selfRead || grantRequest || wallet))
                throw new IllegalArgumentException("Only verified self and user consent may use user identity");
            requireIdentityConfiguration();
        } else requireMerchantConfiguration();
        HttpURLConnection connection = null;
        try {
            URI base = URI.create(properties.getBaseUrl());
            if (!"https".equalsIgnoreCase(base.getScheme()) || base.getHost() == null || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null)
                throw new IllegalArgumentException("Billing endpoint must be trusted HTTPS");
            String url = wallet ? "https://workup.oortcloudsmart.com:2443/bus/apaas-vls-server" + WALLET_PATH
                : base.toString().replaceAll("/+$", "") + path;
            connection = openConnection(URI.create(url));
            connection.setInstanceFollowRedirects(false); connection.setRequestMethod(method);
            connection.setConnectTimeout(5000); connection.setReadTimeout(5000);
            for (Map.Entry<String,String> header : headers.entrySet()) connection.setRequestProperty(header.getKey(), header.getValue());
            connection.setRequestProperty("Accept", "application/json");
            if (requestBody != null) {
                if (key != null) connection.setRequestProperty("Idempotency-Key", key);
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                connection.setDoOutput(true);
                byte[] bytes = requestBody.getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(bytes.length);
                try (java.io.OutputStream output = connection.getOutputStream()) { output.write(bytes); }
            }
            int status = connection.getResponseCode();
            InputStream stream = status < 400 ? connection.getInputStream() : connection.getErrorStream();
            if (stream == null) {
                logDenied(method,path,status,null);
                return new Reply(status,json.createObjectNode());
            }
            try (InputStream input = stream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096]; int size;
                while ((size = input.read(buffer)) != -1) {
                    if (output.size() + size > 262144) throw new IllegalArgumentException("Billing response too large");
                    output.write(buffer, 0, size);
                }
                JsonNode body = json.readTree(new String(output.toByteArray(), StandardCharsets.UTF_8));
                logDenied(method,path,status,body);
                return new Reply(status, body == null ? json.createObjectNode() : body);
            }
        } catch (Exception e) {
            // Do not expose upstream payloads, tokens, URLs or exception causes.
            String kind=e instanceof javax.net.ssl.SSLException?"TLS":e instanceof java.net.SocketTimeoutException?"TIMEOUT":e instanceof java.net.UnknownHostException?"DNS":e instanceof java.net.ConnectException?"CONNECT":e instanceof com.fasterxml.jackson.core.JsonProcessingException?"INVALID_JSON":"TRANSPORT";
            return new Reply(0, json.createObjectNode(),kind);
        } finally { if (connection != null) connection.disconnect(); }
    }
    private static void logDenied(String method,String path,int status,JsonNode body) {
        if (status != 401 && status != 403) return;
        String operation = path.startsWith("/api/v1/external-billing/charges") ? "charge"
            : path.startsWith("/api/v1/external-billing/operations") ? "operation"
            : path.startsWith("/api/v1/external-billing/holds") ? "hold"
            : path.startsWith("/api/user/external-billing/authorizations") ? "user-grant" : "billing";
        boolean userGrant = status == 403 && body != null && "NOT_AUTHORIZED".equals(body.path("error").asText());
        LOG.warn("NewAPI billing denied method={} operation={} httpStatus={} explicitUserGrantError={}",method,operation,status,userGrant);
    }

    protected HttpURLConnection openConnection(URI target) throws java.io.IOException {
        return (HttpURLConnection) target.toURL().openConnection();
    }
    private void requireMerchantConfiguration() {
        String reason = properties.merchantConfigurationReason();
        if (reason != null) throw new IllegalStateException(reason);
    }
    private void requireIdentityConfiguration() {
        String reason = properties.identityConfigurationReason();
        if (reason != null) throw new IllegalStateException(reason);
    }
}
