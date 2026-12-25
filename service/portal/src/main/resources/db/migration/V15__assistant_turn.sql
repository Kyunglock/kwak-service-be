CREATE TABLE IF NOT EXISTS tbl_assistant_turn (
    turn_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    owner_id VARCHAR(255) COLLATE utf8mb4_bin NOT NULL,
    conversation_id CHAR(36) NOT NULL,
    payload JSON NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX owner_history (owner_id, turn_id),
    INDEX owner_conversation (owner_id, conversation_id, turn_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
