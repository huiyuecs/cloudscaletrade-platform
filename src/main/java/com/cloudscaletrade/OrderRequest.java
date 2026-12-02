package com.cloudscaletrade;
import jakarta.validation.constraints.*;
public record OrderRequest(
    @NotBlank @Pattern(regexp="[A-Z]{1,12}") String symbol,
    @NotNull Side side,
    @Min(1) @Max(1000000) long quantity) {
    public enum Side { BUY, SELL }
}
