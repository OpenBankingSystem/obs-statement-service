package ua.obs.statement.domain.storage;

/** HOT keeps the recent retention window on fast storage; COLD keeps the complete history. */
public enum StorageTier { HOT, COLD }
