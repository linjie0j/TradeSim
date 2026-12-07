package com.tradesim.fund.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.DecimalMax;

import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 模拟资金转入、转出请求。
 */
@Getter
@NoArgsConstructor
public class FundTransferRequest {

    @NotBlank
    @Pattern(
            regexp = "^(0|[1-9][0-9]{0,9})(\\.[0-9]{1,2})?$"
    )
    @DecimalMin("0.01")
    @DecimalMax("1000000000.00")
    private String amount;

    @JsonSetter(value = "amount", nulls = Nulls.FAIL)
    public void setAmount(String amount) {
        // A successful Jackson assignment is non-null, including an empty string.
        if (this.amount != null) {
            throw new IllegalArgumentException("Duplicate JSON field: amount");
        }
        this.amount = amount;
    }
}