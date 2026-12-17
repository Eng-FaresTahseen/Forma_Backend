package com.ft.forma.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** POST /api/auth/google. Only the token: any email, id, role or plan sent by a client is ignored. */
@JsonIgnoreProperties(ignoreUnknown = true)
public class GoogleSignInRequest {

    @NotBlank
    @Size(max = 4096)
    private String idToken;

    public String getIdToken() { return idToken; }
    public void setIdToken(String idToken) { this.idToken = idToken; }
}
