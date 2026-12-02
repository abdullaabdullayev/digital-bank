package com.digitalbank.account.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateCustomerRequest(
        @Schema(description = "Azerbaijani personal identification number (FIN), 7 characters", example = "5ABC12D")
        @NotBlank @Pattern(regexp = "[0-9A-Za-z]{7}", message = "must be 7 letters or digits") String nationalId,
        @Schema(example = "Abdulla") @NotBlank @Size(max = 100) String firstName,
        @Schema(example = "Abdullayev") @NotBlank @Size(max = 100) String lastName,
        @Schema(example = "abdulla@example.com") @NotBlank @Email @Size(max = 254) String email,
        @Schema(description = "Keycloak user id to link. Staff only; a customer registering themselves is "
                + "always linked to their own login and this field is ignored.")
        @Size(max = 64) String keycloakUserId) {
}
