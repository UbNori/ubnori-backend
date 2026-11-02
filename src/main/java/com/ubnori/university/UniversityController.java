package com.ubnori.university;

import com.ubnori.global.response.ApiResponse;
import com.ubnori.university.dto.UniversityResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "학교")
@RestController
@RequestMapping("/api/universities")
@RequiredArgsConstructor
public class UniversityController {

    private final UniversityService universityService;

    @Operation(
            summary = "참여 학교 목록·검색",
            description = "로그인 없이 부를 수 있다. 이름·약칭에 검색어가 들어간 학교를 이름순으로 최대 100개 돌려준다. 검색어가 없으면 전체.")
    @SecurityRequirements
    @GetMapping
    public ApiResponse<List<UniversityResponse>> search(
            @RequestParam(required = false) @Size(max = 30, message = "검색어는 30자 이하여야 합니다.")
                    String query) {
        return ApiResponse.ok(universityService.search(query));
    }
}
