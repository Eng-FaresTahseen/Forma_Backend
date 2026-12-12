package com.ft.forma.dto;

import com.ft.forma.entity.identity.User;

/** Admin-only API shapes (Milestone 2C-2). Never the entity, never passwordHash or tokens. */
public final class AdminDtos {

    private AdminDtos() {}

    /**
     * GET /api/admin/me: who the signed-in administrator is. role is the account role (USER or
     * ADMIN); plan is the effective subscription plan (FREE or PREMIUM). They are independent.
     */
    public record AdminMeResponse(
            String id,
            String publicId,
            String name,
            String email,
            String role,
            String plan
    ) {
        public static AdminMeResponse from(User u) {
            return new AdminMeResponse(
                    u.getId().toString(),
                    u.getPublicId(),
                    u.getName(),
                    u.getEmail(),
                    u.getRole().name(),
                    u.getEffectivePlan().name()
            );
        }
    }
}
