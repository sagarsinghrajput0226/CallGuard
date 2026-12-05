package com.callguard.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.data.domain.Page;

import java.util.List;

/**
 * Immutable paginated response wrapper providing stable OpenAPI schemas.
 */
@Schema(description = "Paginated query response")
public record PagedResponseDto<T>(
        List<T> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last
) {

    public PagedResponseDto {
        content = content == null ? List.of() : List.copyOf(content);
    }

    public static <T> PagedResponseDto<T> from(Page<T> springPage) {
        return new PagedResponseDto<>(
                springPage.getContent(),
                springPage.getNumber(),
                springPage.getSize(),
                springPage.getTotalElements(),
                springPage.getTotalPages(),
                springPage.isFirst(),
                springPage.isLast()
        );
    }
}
