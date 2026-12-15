package com.chipsupply.audit;

import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Arrays;
import com.chipsupply.common.Result;

@Aspect
@Component
public class AuditAspect {
    private final AuditService auditService;
    private final TransactionTemplate transactions;
    private final TransactionTemplate failedOperations;

    public AuditAspect(AuditService auditService, PlatformTransactionManager transactionManager) {
        this.auditService = auditService;
        this.transactions = new TransactionTemplate(transactionManager);
        this.failedOperations = new TransactionTemplate(transactionManager);
        this.failedOperations.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Around("@annotation(auditable)")
    public Object audit(ProceedingJoinPoint point, Auditable auditable) throws Throwable {
        HttpServletRequest request = ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes()).getRequest();
        String resourceId = resolveResourceId(point);
        try {
            return transactions.execute(status -> proceedInTransaction(point, auditable, request, resourceId));
        } catch (AuditedInvocationFailure failure) {
            Throwable businessFailure = failure.getCause();
            // 业务写入已经回滚。失败记录独立提交，避免持久化异常中可能包含的原始请求。
            try {
                failedOperations.executeWithoutResult(status -> auditService.record(
                        auditable.action(), auditable.resourceType(), resourceId,
                        "FAILURE", businessFailure.getClass().getSimpleName(), request));
            } catch (Throwable auditFailure) {
                businessFailure.addSuppressed(auditFailure);
            }
            throw businessFailure;
        }
    }

    private Object proceedInTransaction(ProceedingJoinPoint point, Auditable auditable,
                                        HttpServletRequest request, String resourceId) {
        Object result;
        try {
            result = point.proceed();
        } catch (Throwable businessFailure) {
            throw new AuditedInvocationFailure(businessFailure);
        }

        boolean success = !(result instanceof Result<?> apiResult) || Integer.valueOf(200).equals(apiResult.getCode());
        auditService.record(auditable.action(), auditable.resourceType(), resourceId,
                success ? "SUCCESS" : "FAILURE",
                success ? "业务操作成功" : "业务拒绝: " + ((Result<?>) result).getMessage(), request);
        return result;
    }

    private String resolveResourceId(ProceedingJoinPoint point) {
        MethodSignature signature = (MethodSignature) point.getSignature();
        String[] names = signature.getParameterNames();
        Object[] args = point.getArgs();
        if (names == null) return null;
        for (int i = 0; i < names.length; i++) {
            if (Arrays.asList("id", "orderId", "partId", "supplierId").contains(names[i])) {
                return args[i] == null ? null : String.valueOf(args[i]);
            }
        }
        return null;
    }

    private static final class AuditedInvocationFailure extends RuntimeException {
        private AuditedInvocationFailure(Throwable cause) {
            super(cause);
        }
    }
}
