package tz.co.msingi.cims.executive;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** b156: the group of colleges - side by side for the Group executive; set up by Msingi in the platform console. */
@Tag(name = "Executives")
@RestController
@RequiredArgsConstructor
public class GroupController {

    private final GroupService service;

    public record GroupRequest(String name, List<Long> tenantIds) {
    }

    @Operation(summary = "b156: every college of the group side by side (Group executive)")
    @GetMapping("/api/executive/group")
    @PreAuthorize("hasRole('GROUP_EXECUTIVE')")
    public GroupService.GroupView group() {
        return service.view();
    }

    @Operation(summary = "b156: the groups of colleges")
    @GetMapping("/api/platform/groups")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public List<GroupService.Group> groups() {
        return service.groups();
    }

    @Operation(summary = "b156: set up a group of colleges")
    @PostMapping("/api/platform/groups")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public GroupService.Group create(@RequestBody GroupRequest r) {
        return service.save(null, r.name(), r.tenantIds());
    }

    @Operation(summary = "b156: rename a group or change its colleges")
    @PutMapping("/api/platform/groups/{id}")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public GroupService.Group update(@PathVariable Long id, @RequestBody GroupRequest r) {
        return service.save(id, r.name(), r.tenantIds());
    }

    @Operation(summary = "b156: remove a group (its colleges stay as they are)")
    @DeleteMapping("/api/platform/groups/{id}")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public void delete(@PathVariable Long id) {
        service.delete(id);
    }
}
