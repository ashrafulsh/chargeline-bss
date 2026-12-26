create index usage_match_live_events on usage_match (tenant_id, live_session_id)
  where live_session_id is not null and kind = 'EVENT';
