package com.ubnori.verification.dto;

import com.ubnori.verification.UploadPolicy;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

/** 올리려는 파일의 정보. URL은 이 종류·크기로만 올릴 수 있게 서명된다. */
public record UploadUrlRequest(
        @NotBlank(message = "파일 종류를 입력해 주세요.")
                @Pattern(
                        regexp = UploadPolicy.CONTENT_TYPE_PATTERN,
                        message = "PDF, JPG, PNG 파일만 올릴 수 있습니다.")
                String contentType,
        @NotNull(message = "파일 크기를 입력해 주세요.")
                @Positive(message = "비어 있는 파일은 올릴 수 없습니다.")
                @Max(value = UploadPolicy.MAX_SIZE_BYTES, message = "파일은 10MB 이하여야 합니다.")
                Long sizeBytes) {}
