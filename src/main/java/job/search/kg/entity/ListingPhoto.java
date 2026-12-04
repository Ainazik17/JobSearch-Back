package job.search.kg.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/** Фото к разовому заданию или к услуге (работы специалиста) */
@Entity
@Table(name = "listing_photos")
@Data
@NoArgsConstructor
public class ListingPhoto {

    public enum Kind { GIG, SERVICE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Kind kind;

    @Column(name = "listing_id", nullable = false)
    private Long listingId;

    /** Ключ объекта в хранилище; ссылку выдаём presigned */
    @Column(nullable = false, length = 500)
    private String url;

    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder = 0;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
