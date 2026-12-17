package com.ft.forma.service;

import com.ft.forma.service.CoachContextBuilder.Topic;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CoachContextTopicsTest {

    @Test
    void topicsFollowTheQuestion() {
        assertTrue(CoachContextBuilder.detectTopics("How much protein should I eat?").contains(Topic.NUTRITION));
        assertTrue(CoachContextBuilder.detectTopics("Is my bench press routine ok?").contains(Topic.WORKOUT));
        assertTrue(CoachContextBuilder.detectTopics("I want to lose weight").contains(Topic.PROGRESS));
        assertTrue(CoachContextBuilder.detectTopics("كام سعرات احتاج").contains(Topic.NUTRITION));
        assertTrue(CoachContextBuilder.detectTopics("اعمل لي خطة تمارين مناسبة").contains(Topic.WORKOUT));
        assertTrue(CoachContextBuilder.detectTopics("محتاج برنامج تغذية وأكل صحي").contains(Topic.NUTRITION));
    }

    @Test
    void noClearTopicMeansEmptyAndNullIsSafe() {
        assertTrue(CoachContextBuilder.detectTopics("hello").isEmpty());
        assertTrue(CoachContextBuilder.detectTopics(null).isEmpty());
        assertTrue(CoachContextBuilder.detectTopics("   ").isEmpty());
    }
}
