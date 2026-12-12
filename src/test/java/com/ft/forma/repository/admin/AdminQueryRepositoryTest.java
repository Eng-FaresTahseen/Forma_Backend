package com.ft.forma.repository.admin;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AdminQueryRepositoryTest {
    @Test
    void likeWildcardsInSearchTextAreEscaped() {
        assertEquals("a\\%b\\_c\\\\d", AdminQueryRepository.escapeLike("a%b_c\\d"));
    }
}
