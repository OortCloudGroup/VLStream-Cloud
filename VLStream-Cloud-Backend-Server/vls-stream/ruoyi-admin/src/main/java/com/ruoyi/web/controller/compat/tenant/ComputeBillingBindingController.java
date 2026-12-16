package com.ruoyi.web.controller.compat.tenant;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeBillingLifecycleService;
import com.ruoyi.vlstream.test.vlstream.compute.ComputePaidRunService;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeBillingPolicy;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeOriginalReleaseService;
import com.ruoyi.vlstream.test.vlstream.compute.billing.BillingPayer;
import com.ruoyi.vlstream.test.vlstream.compute.billing.ComputeBillingSettlementService;
import com.ruoyi.vlstream.test.vlstream.compute.billing.ComputeBillingAccountService;
import com.ruoyi.vlstream.test.vlstream.compute.billing.ComputeBillingTrialGuard;
import com.ruoyi.vlstream.test.vlstream.compute.billing.ExternalBillingProperties;
import com.ruoyi.vlstream.test.vlstream.compute.billing.NewApiBillingClient;
import org.springblade.core.tool.api.R;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestBody;
import java.util.LinkedHashMap;
import java.util.Map;

/** Current-payer product endpoints. Capabilities/quotes are separate from explicit consent
 * and durable paid-run acceptance; merchant credentials never leave the backend. */
@RestController
@RequestMapping("/vlsCompute/billing")
@cn.dev33.satoken.annotation.SaCheckLogin
public class ComputeBillingBindingController {
    private final ComputePlatformAuthorizationService authorization;
    private final ObjectProvider<NewApiBillingClient> clients;
    private final ComputeBillingSettlementService settlements;
    private final ComputeBillingLifecycleService lifecycle;
    @org.springframework.beans.factory.annotation.Autowired private ComputeBillingAccountService accounts;
    @org.springframework.beans.factory.annotation.Autowired private ExternalBillingProperties properties;
    @org.springframework.beans.factory.annotation.Autowired private ComputePaidRunService paidRuns;
    @org.springframework.beans.factory.annotation.Autowired private ComputeBillingPolicy billingPolicy;
    public ComputeBillingBindingController(ComputePlatformAuthorizationService authorization,ObjectProvider<NewApiBillingClient> clients,
                                         ComputeBillingSettlementService settlements,ComputeBillingLifecycleService lifecycle){
        this.authorization=authorization;this.clients=clients;this.settlements=settlements;this.lifecycle=lifecycle;
    }
    @cn.dev33.satoken.annotation.SaCheckPermission("vls:menu:compute-market")
    @GetMapping("/identity")
    public R<BillingPayer> identity(){return R.data(authorization.billingPayer(identityClient()));}
    /** Configuration presence only: never contacts NewAPI or creates permissions. */
    @cn.dev33.satoken.annotation.SaCheckPermission("vls:menu:compute-market")
    @GetMapping("/capabilities")
    public R<Map<String,Object>> capabilities(){
        Map<String,Object> view=new LinkedHashMap<>();
        boolean clientAvailable=clients.getIfAvailable()!=null;
        view.put("identityAvailable",properties.hasIdentityConfiguration()&&clientAvailable);
        view.put("accountAvailable",(properties.workUpMerchant() || properties.hasMerchantConfiguration()) && clientAvailable);
        String reason=properties.unavailableReason();
        if (!workUpHost && properties.workUpMerchant() && !properties.hasMerchantConfiguration()) {
            reason = "本环境支持查询本人余额，暂未开放付费开机";
        }
        if(reason==null)try {
            if(properties.getHoldStopLeadSeconds()<billingPolicy.checkedStopBudgetSeconds(properties.getVerifiedProviderStopSeconds()))
                reason="余额到期停机提前量未覆盖可靠停机预算";
        } catch(IllegalArgumentException invalid){reason=invalid.getMessage();}
        view.put("paidAdmissionEnabled",properties.paidConfigured()&&clientAvailable&&reason==null);
        view.put("unavailableReason",reason==null&&!clientAvailable?"平台计费客户端不可用，请检查服务启动错误":reason);
        return R.data(view);
    }
    @org.springframework.beans.factory.annotation.Value("${vls.workup.wallet.enabled:false}")
    private boolean workUpHost;

    public static class AccountCheck {
        public boolean acceptBillingPermissions;
    }
    @cn.dev33.satoken.annotation.SaCheckPermission("vls:menu:compute-market")
    @PostMapping("/account/check")
    public R<ComputeBillingAccountService.Account> account(@RequestBody AccountCheck request){
        if(request==null||!request.acceptBillingPermissions)throw new ServiceException("请先确认平台余额查询与GPU计费权限");
        if (!workUpHost && properties.workUpMerchant()) {
            NewApiBillingClient client = identityClient();
            BillingPayer payer = newOperationPayer(client);
            try {
                try { return R.data(authorization.workUpAccount(client, payer)); }
                catch (IllegalStateException missing) {
                    if (!"BILLING_NOT_AUTHORIZED".equals(missing.getMessage())) throw missing;
                    authorization.acceptBillingPermissions(client, payer);
                    return R.data(authorization.workUpAccount(client, payer));
                }
            } catch (IllegalStateException failure) { throw accountFailure(failure); }
        }
        NewApiBillingClient client=merchantClient();
        BillingPayer payer=newOperationPayer(client);
        com.fasterxml.jackson.databind.JsonNode config=client.config();
        return R.data(checkAcceptedAccount(payer,client,config));
    }
    /** Only explicit balance/start actions enter this flow; page polling and original-order recovery never grant. */
    private ComputeBillingAccountService.Account checkAcceptedAccount(BillingPayer payer,NewApiBillingClient client,
                                                                      com.fasterxml.jackson.databind.JsonNode config) {
        try {
            try { return accounts.check(payer,client,config,true); }
            catch(IllegalStateException missing) {
                if(!"BILLING_NOT_AUTHORIZED".equals(missing.getMessage()))throw missing;
                authorization.acceptBillingPermissions(client,payer);
                return accounts.check(payer,client,config,true);
            }
        } catch(IllegalStateException unavailable){throw accountFailure(unavailable);}
    }
    private ServiceException accountFailure(IllegalStateException failure) {
        String code=failure.getMessage();
        if("BILLING_GRANT_REVOKED".equals(code))return new ServiceException("您已撤销 VLS 计费授权，请在平台账户设置中重新授权");
        if("BILLING_GRANT_SCOPES_MISSING".equals(code))return new ServiceException("VLS 计费授权范围不完整，请在平台账户设置中确认余额查询和 GPU 计费权限");
        if("BILLING_MERCHANT_AUTH_FAILED".equals(code))return new ServiceException("平台计费商户认证失败，请联系管理员检查商户凭据与权限");
        if("BILLING_MERCHANT_NOT_FOUND".equals(code))return new ServiceException("平台未找到 VLS 计费商户，请联系管理员核对计费环境、商户编号和密钥是否匹配");
        if("BILLING_NOT_AUTHORIZED".equals(code))return new ServiceException("平台计费授权尚未生效，请在平台账户设置中检查 VLS 授权");
        if("BILLING_GRANT_LOOKUP_FAILED".equals(code))return new ServiceException("无法确认平台已有的计费授权，未提交新授权，请联系管理员检查平台授权查询接口");
        if("BILLING_GRANT_CREATE_FAILED".equals(code))return new ServiceException("平台未确认本次计费授权申请，请在平台账户设置中检查 VLS 授权");
        if("BILLING_GRANT_VERIFY_FAILED".equals(code))return new ServiceException("平台已受理计费授权，但复查时未确认生效，请稍后重新查询余额");
        if("BILLING_IDENTITY_CHANGED".equals(code))return new ServiceException("平台账户已变化，请重新登录后查询余额");
        return new ServiceException("平台余额暂未确认，请稍后重试");
    }
    @cn.dev33.satoken.annotation.SaCheckPermission("vls:menu:compute-market")
    @PostMapping("/nodes/{nodeId}/quote")
    public R<ComputePaidRunService.View> quote(@PathVariable Long nodeId){
        NewApiBillingClient client=merchantClient();
        BillingPayer payer=newOperationPayer(client);
        com.fasterxml.jackson.databind.JsonNode config=client.config();
        return R.data(paidRuns.quote(nodeId,payer,config,availableQuota(payer,client,config)));
    }
    @cn.dev33.satoken.annotation.SaCheckPermission("vls:menu:compute-market")
    @GetMapping("/runs")
    public R<java.util.List<ComputePaidRunService.View>> runs(){return R.data(paidRuns.list(authorization.billingPayer(identityClient())));}
    @cn.dev33.satoken.annotation.SaCheckPermission("vls:menu:compute-market")
    @GetMapping("/runs/{runId}")
    public R<ComputePaidRunService.View> run(@PathVariable String runId){return R.data(paidRuns.detail(runId,authorization.billingPayer(identityClient())));}
    /** The original run identifies the pending archive; payer, instance and price stay server-owned.
     * This only prepares a fresh quote. The existing explicit accept flow owns funding/start. */
    @cn.dev33.satoken.annotation.SaCheckPermission("vls:menu:compute-market")
    @PostMapping("/runs/{sourceRunId}/archive-recovery-quote")
    public R<ComputePaidRunService.View> archiveRecoveryQuote(@PathVariable String sourceRunId){
        NewApiBillingClient client=merchantClient();
        BillingPayer payer=newOperationPayer(client);
        com.fasterxml.jackson.databind.JsonNode config=client.config();
        return R.data(paidRuns.quoteArchiveRecovery(sourceRunId,payer,config,availableQuota(payer,client,config)));
    }

    /** Explicit paid-start action: the current wallet balance determines this order's funding window. */
    private String availableQuota(BillingPayer payer,NewApiBillingClient client,com.fasterxml.jackson.databind.JsonNode config){
        return checkAcceptedAccount(payer,client,config).getAvailableQuota();
    }
    @cn.dev33.satoken.annotation.SaCheckPermission("vls:menu:compute-market")
    @PostMapping("/runs/{runId}/accept")
    public R<ComputePaidRunService.View> accept(@PathVariable String runId,@RequestBody AccountCheck request){
        if(request==null||!request.acceptBillingPermissions)throw new ServiceException("请确认本次报价与平台计费权限");
        NewApiBillingClient client=merchantClient();BillingPayer payer=newOperationPayer(client);
        ComputePaidRunService.View original=paidRuns.get(runId,payer);
        if("QUOTED".equals(original.getState())){
            paidRuns.requireQuoteOrigin(runId,payer);
            ComputeBillingAccountService.Account account=checkAcceptedAccount(payer,client,client.config());
            if(new java.math.BigInteger(account.getAvailableQuota()).compareTo(new java.math.BigInteger(original.getReserveQuota()))<0)
                throw new ServiceException("平台可用余额不足，请充值后重新确认本次开机");
        }
        return R.data(paidRuns.accept(runId,payer));
    }
    @cn.dev33.satoken.annotation.SaCheckPermission("vls:menu:compute-market")
    @PostMapping("/runs/{runId}/resume-settlement")
    public R<ComputePaidRunService.View> resumeSettlement(@PathVariable String runId,@RequestBody AccountCheck request) {
        if (request == null || !request.acceptBillingPermissions) throw new ServiceException("请先确认原订单计费授权");
        NewApiBillingClient client = merchantClient();
        BillingPayer payer = authorization.billingPayer(client);
        ComputePaidRunService.View original = paidRuns.get(runId,payer);
        if (!original.isSettlementAuthorizationRequired()) return R.data(original);
        paidRuns.requireQuoteOrigin(runId,payer);
        settlements.requireBoundOrigin(original.getUsageId());
        try { authorization.acceptBillingPermissions(client,payer); }
        catch (IllegalStateException failure) { throw accountFailure(failure); }
        return R.data(paidRuns.resumeAuthorizedSettlement(runId,payer,client));
    }

    @cn.dev33.satoken.annotation.SaCheckPermission("vls:menu:compute-market")
    @PostMapping("/runs/{runId}/stop")
    public R<ComputePaidRunService.View> stop(@PathVariable String runId,@RequestBody(required=false) ComputeOriginalReleaseService.Request request){
        BillingPayer payer=authorization.billingPayer(identityClient());
        return R.data(request==null?paidRuns.stop(runId,payer):paidRuns.stop(runId,payer,request));
    }
    public R<ComputePaidRunService.View> stop(String runId){return stop(runId,null);}
    @cn.dev33.satoken.annotation.SaCheckPermission("vls:menu:compute-market")
    @PostMapping("/sessions/{usageId}/bind")
    public R<String> bind(@PathVariable String usageId){
        NewApiBillingClient client=merchantClient();BillingPayer payer=newOperationPayer(client);
        settlements.requireBoundOrigin(usageId);
        settlements.bindAcceptedUsage(usageId,payer,client.config());
        lifecycle.arm(usageId,payer);
        return R.data("已保存当前可信付款身份与实例占用快照；收费准入还须通过本次预冻结与安全停机检查");
    }
    /** Gate only new work, after the authoritative self lookup and before any wallet/config call.
     * Existing runs must remain queryable/stoppable even if the trial expires or becomes invalid. */
    private BillingPayer newOperationPayer(NewApiBillingClient client){
        BillingPayer payer=authorization.billingPayer(client);
        ComputeBillingTrialGuard.requirePayerScope(properties,payer);
        return payer;
    }
    private NewApiBillingClient merchantClient(){
        if(!properties.hasMerchantConfiguration())throw new ServiceException(properties.merchantConfigurationReason());
        return identityClient();
    }
    private NewApiBillingClient identityClient(){
        if(!properties.hasIdentityConfiguration())throw new ServiceException(properties.identityConfigurationReason());
        NewApiBillingClient client=clients.getIfAvailable();
        if(client==null)throw new ServiceException("平台计费客户端不可用，请检查服务启动错误");
        return client;
    }
}
