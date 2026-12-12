package com.ubnori.admin.dto;

import jakarta.validation.constraints.NotNull;

public record ResolveReportRequest(@NotNull(message = "처리 방법을 선택해 주세요.") ResolveAction action) {}
