package com.typedash.room;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Loads paragraphs from paragraphs.txt (separated by lines containing only ---).
 */
@Service
public class ParagraphService {

    private final List<String> paragraphs;

    public ParagraphService() throws IOException {
        try (InputStream in = new ClassPathResource("paragraphs.txt").getInputStream()) {
            String raw = new String(in.readAllBytes(), UTF_8);
            paragraphs = Arrays.stream(raw.split("(?m)^---\\s*$"))
                    .map(s -> s.trim().replaceAll("\\s+", " "))
                    .filter(s -> !s.isEmpty())
                    .toList();
        }
        if (paragraphs.isEmpty()) throw new IllegalStateException("paragraphs.txt is empty");
    }

    public String random() {
        return paragraphs.get(ThreadLocalRandom.current().nextInt(paragraphs.size()));
    }

    /**
     * Random paragraph, avoiding an immediate repeat of the previous one.
     */
    public String randomExcept(String previous) {
        if (previous == null || paragraphs.size() < 2) return random();
        String next;
        do {
            next = random();
        } while (next.equals(previous));
        return next;
    }
}
