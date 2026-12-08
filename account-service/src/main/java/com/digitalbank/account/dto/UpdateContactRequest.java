package com.digitalbank.account.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateContactRequest(
        @Schema(example = "Abdulla") @NotBlank @Size(max = 100) String firstName,
        @Schema(example = "Abdullayev") @NotBlank @Size(max = 100) String lastName,
        @Schema(example = "abdulla@example.com") @NotBlank @Email @Size(max = 254) String email) {
}
