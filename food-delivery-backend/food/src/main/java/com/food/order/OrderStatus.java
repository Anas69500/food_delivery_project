package com.food.order;

public enum OrderStatus {
    PLACED, ACCEPTED, READY, PICKED_UP, DELIVERED, CANCELLED;

    /** The whole state machine: is this move legal for this role? Ownership is checked by the caller. */
    public boolean canMove(OrderStatus to, String role) {
        boolean admin = role.equals("ADMIN");
        if (to == CANCELLED) return switch (this) {
            case PLACED -> admin || role.equals("CUSTOMER") || role.equals("RESTAURANT");
            case ACCEPTED, READY -> admin || role.equals("RESTAURANT");
            default -> false;
        };
        return switch (this) {
            case PLACED -> to == ACCEPTED && (admin || role.equals("RESTAURANT"));
            case ACCEPTED -> to == READY && (admin || role.equals("RESTAURANT"));
            case READY -> to == PICKED_UP && (admin || role.equals("RIDER"));
            case PICKED_UP -> to == DELIVERED && (admin || role.equals("RIDER"));
            default -> false;
        };
    }
    public boolean terminal() { return this == DELIVERED || this == CANCELLED; }
}
