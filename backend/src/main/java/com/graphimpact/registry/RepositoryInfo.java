package com.graphimpact.registry;

public record RepositoryInfo(String id, String name, String path, long createdAt) {
    /** Graph namespace of the main graph. */
    public String namespace() {
        return id;
    }

    public String verifyNamespace() {
        return id + "__verify";
    }

    public String evalNamespace() {
        return id + "__eval";
    }
}
