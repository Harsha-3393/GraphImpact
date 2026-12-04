package com.graphimpact.history;

import com.graphimpact.config.GraphImpactProperties;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * Classifies bug-fixing commits from their message with a configurable keyword regex (the SZZ-style heuristic used
 * widely in mining-software-repositories research). It is a heuristic: it can miss fixes and flag non-fixes.
 */
@Component
public class CommitClassifier {
    private final Pattern bugFix;

    public CommitClassifier(GraphImpactProperties properties) {
        this.bugFix = Pattern.compile(properties.getHistory().getBugFixPattern(), Pattern.CASE_INSENSITIVE);
    }

    public boolean isBugFix(String message) {
        return message != null && bugFix.matcher(message).find();
    }
}
