package com.ubnori.moderation.dto;

import com.ubnori.moderation.ReportReason;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 신고 사유가 기타(OTHER)이면 설명(memo)이 있어야 한다. 오류는 memo 필드에 붙는다. */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = MemoRequiredForOtherReport.Validator.class)
public @interface MemoRequiredForOtherReport {

    String message() default "사유가 '기타'일 때는 설명을 적어 주세요.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator
            implements ConstraintValidator<MemoRequiredForOtherReport, CreateReportRequest> {

        @Override
        public boolean isValid(CreateReportRequest value, ConstraintValidatorContext context) {
            if (value == null
                    || value.reason() != ReportReason.OTHER
                    || (value.memo() != null && !value.memo().isBlank())) {
                return true;
            }
            context.disableDefaultConstraintViolation();
            context.buildConstraintViolationWithTemplate(
                            context.getDefaultConstraintMessageTemplate())
                    .addPropertyNode("memo")
                    .addConstraintViolation();
            return false;
        }
    }
}
