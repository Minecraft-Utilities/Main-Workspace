package xyz.mcutils.backend.model.domain.player;

/**
 * The statistic the players list is ranked by. Each one is backed by an index that returns rows already
 * in rank order, so adding a value here means adding a matching index and repository query.
 */
public enum PlayerListSort {
    MONTHLY_VIEWS,
    NAME_CHANGES,
    SUBMITTED_UUIDS
}
