package com.ubnori.university;

import com.ubnori.global.response.ApiResponse;
import com.ubnori.university.dto.UniversityResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "학교")
@RestController
@RequestMapping("/api/universities")
@RequiredArgsConstructor
public class UniversityController {

    private final UniversityService universityService;
    private final UniversitySymbolService symbolService;

    @Operation(
            summary = "참여 학교 목록·검색",
            description = "로그인 없이 부를 수 있다. 이름·약칭에 검색어가 들어간 학교를 이름순으로 최대 300개 돌려준다. 검색어가 없으면 전체.")
    @SecurityRequirements
    @GetMapping
    public ApiResponse<List<UniversityResponse>> search(
            @RequestParam(required = false) @Size(max = 30, message = "검색어는 30자 이하여야 합니다.")
                    String query) {
        return ApiResponse.ok(universityService.search(query));
    }

    @Operation(
            summary = "학교 심볼 이미지",
            description =
                    "로그인 없이 부를 수 있다. PNG를 그대로 돌려준다. 심볼이 없으면 404 SYMBOL_NOT_FOUND. "
                            + "학교 목록의 symbolUrl을 그대로 쓰면 심볼이 바뀌었을 때 새로 받는다.")
    @SecurityRequirements
    @GetMapping("/{id}/symbol")
    public ResponseEntity<byte[]> symbol(@PathVariable long id) {
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .header(HttpHeaders.CACHE_CONTROL, "public, max-age=86400")
                .body(symbolService.load(id));
    }
}
