package net.geoprism.geoai.explorer.core.entity;

import java.time.Instant;

import org.hibernate.Length;
import org.hibernate.annotations.CreationTimestamp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import net.geoprism.geoai.explorer.core.model.HistoryMessageType;

/**
 * One message of a {@link Conversation}, from either the user or the AI.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Entity
@Table(name = "conversation_message")
public class ConversationMessage
{

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long               id;

  @ManyToOne
  @JoinColumn(name = "conversation", nullable = false)
  private Conversation       conversation;

  @Enumerated(EnumType.STRING)
  @Column(name = "type", nullable = false)
  private HistoryMessageType type;

  @Column(name = "content", nullable = false, length = Length.LONG32)
  private String             content;

  /**
   * The whole answer ({@link net.geoprism.geoai.explorer.core.model.Message})
   * as JSON, so it can be shown again with its map statement, reasoning and
   * report selection. Null for the user's messages.
   */
  @Column(name = "response", length = Length.LONG32)
  private String             response;

  @CreationTimestamp
  @Column(name = "created_date", nullable = false, updatable = false)
  private Instant            createdDate;
}
