package com.goodcontent.poweredchunkloaders;

/** Server-side compare-and-merge of fields an operator actually changed. */
record AtmosphericSettingsEdit(int radius, int priority) {
    static AtmosphericSettingsEdit apply(AtmosphericSettingsEdit opened, AtmosphericSettingsEdit requested,
                                         AtmosphericSettingsEdit current) {
        boolean radiusEdited = opened.radius != requested.radius;
        boolean priorityEdited = opened.priority != requested.priority;
        if ((radiusEdited && current.radius != opened.radius && current.radius != requested.radius)
                || (priorityEdited && current.priority != opened.priority && current.priority != requested.priority)) return null;
        return new AtmosphericSettingsEdit(radiusEdited ? requested.radius : current.radius,
                priorityEdited ? requested.priority : current.priority);
    }
}
