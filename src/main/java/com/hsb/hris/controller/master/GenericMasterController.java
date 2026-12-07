package com.hsb.hris.controller.master;

import com.hsb.hris.security.BusinessCenterScope;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Optional;

/**
 * A lightweight generic controller that can be used for simple master entities
 * by wiring a repository bean into the constructor in a @Configuration class or
 * by subclassing and providing the proper path.
 */
public abstract class GenericMasterController<T, ID> {

    protected final JpaRepository<T, ID> repo;

    protected GenericMasterController(JpaRepository<T, ID> repo) { this.repo = repo; }

    @GetMapping
    public List<T> list(@RequestParam(value = "businessCenter", required = false) String businessCenter) { return repo.findAll(); }

    @GetMapping("/{id}")
    public ResponseEntity<T> get(@PathVariable ID id) {
        Optional<T> o = repo.findById(id);
        return o.map(ResponseEntity::ok).orElse(ResponseEntity.notFound().build());
    }

    @PostMapping
    @SuppressWarnings("unchecked")
    public T create(@RequestBody T entity) {
        // save() overwrites a record with the same id, so creating over another center's record is refused
        Object id = idOf(entity);
        Optional<T> existing = Optional.empty();
        if (id != null) {
            try {
                existing = repo.findById(normalizeId((ID) id));
            } catch (RuntimeException ex) {
                // an id of another type: nothing to compare against
            }
        }
        existing.ifPresent(BusinessCenterScope::assertWritable);
        return repo.save(entity);
    }

    @PutMapping("/{id}")
    public ResponseEntity<T> update(@PathVariable ID id, @RequestBody T entity) {
        Optional<T> existing = repo.findById(id);
        if (existing.isEmpty()) return ResponseEntity.notFound().build();
        BusinessCenterScope.assertWritable(existing.get());
        return ResponseEntity.ok(repo.save(entity));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable ID id) {
        repo.findById(normalizeId(id)).ifPresent(BusinessCenterScope::assertWritable);
        repo.deleteById(normalizeId(id));
        return ResponseEntity.noContent().build();
    }

    /**
     * The value of an entity's single @Id field, or null when it has none or a composite key
     * (composite-key records carry an EPF number, which the request advice already checks).
     */
    private Object idOf(T entity) {
        java.lang.reflect.Field idField = null;
        for (java.lang.reflect.Field field : entity.getClass().getDeclaredFields()) {
            if (field.isAnnotationPresent(jakarta.persistence.Id.class)) {
                if (idField != null) return null;
                idField = field;
            }
        }
        if (idField == null) return null;
        try {
            idField.setAccessible(true);
            return idField.get(entity);
        } catch (IllegalAccessException ex) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private ID normalizeId(ID id) {
        if (id instanceof String value) return (ID) value.trim();
        return id;
    }
}
