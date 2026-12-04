package job.search.kg.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** Отклик на задание / заявка на услугу: кто и как связался с автором (одна строка на человека и объявление) */
@Entity
@Table(name = "listing_contacts")
@Data
@NoArgsConstructor
public class ListingContact {

    public enum Channel { PHONE, WHATSAPP, TELEGRAM, BOT }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private ListingPhoto.Kind kind;

    @Column(name = "listing_id", nullable = false)
    private Long listingId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Channel channel;

    @Column(nullable = false)
    private Integer times = 1;

    @Column(name = "first_at", nullable = false)
    private LocalDateTime firstAt;

    @Column(name = "last_at", nullable = false)
    private LocalDateTime lastAt;
}
