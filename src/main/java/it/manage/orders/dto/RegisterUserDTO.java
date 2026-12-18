package it.manage.orders.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * Dati di registrazione di un utente. Il ruolo non ne fa parte: lo assegna il server.
 */
@Data
public class RegisterUserDTO {
    @NotBlank
    @Size(max = 255)
    private String username;

    @NotBlank
    private String password;
}
