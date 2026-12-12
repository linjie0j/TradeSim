package com.tradesim.user.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.constraints.NotEmpty;
import lombok.Getter;

@Getter
public class ChangePasswordRequest {
    @NotEmpty
    private String currentPassword;
    @NotEmpty
    private String newPassword;

    @JsonSetter(nulls = Nulls.FAIL)
    public void setCurrentPassword(String value) {
        if (currentPassword != null) {
            throw new IllegalArgumentException("Duplicate currentPassword");
        }
        currentPassword = value;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    public void setNewPassword(String value) {
        if (newPassword != null) {
            throw new IllegalArgumentException("Duplicate newPassword");
        }
        newPassword = value;
    }
}
