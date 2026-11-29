package com.api.supermercado.exception;

public class StockInsuficienteException extends RuntimeException {
    public StockInsuficienteException(String message) { super(message); }
}
