package com.graphimpact.git;

import java.util.List;

public record CommitInfo(String sha, String shortSha, String message, String author, long timeEpochSeconds,
                         List<String> parents) {
}
