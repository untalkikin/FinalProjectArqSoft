package com.stockmarket.userservice.auth;

/**
 * Roles de StockMarket 2.0. Viajan en el claim {@code roles} del JWT (lista) y Spring Security los expone como
 * {@code ROLE_ADMIN} / {@code ROLE_INVERSIONISTA}. Market y Wallet ya leen el mismo claim.
 */
public enum Role {
    /** Administra usuarios y roles; en Market, cambia precios y controla el simulador. */
    ADMIN,
    /** Rol por defecto de toda cuenta creada con el registro público. */
    INVERSIONISTA
}
