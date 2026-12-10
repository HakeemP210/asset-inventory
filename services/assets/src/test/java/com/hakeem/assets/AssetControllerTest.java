package com.hakeem.assets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.ResourceAccessException;

@WebMvcTest(AssetController.class)
class AssetControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AssetRepository repository;

    @MockitoBean
    private EmployeeClient employeeClient;

    @Test
    void createIgnoresClientSuppliedId() throws Exception {
        when(repository.save(any(Asset.class))).thenAnswer(call -> call.getArgument(0));

        mockMvc.perform(post("/api/assets")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"id": 1, "assetTag": "LAPTOP-02"}
                    """))
            .andExpect(status().isOk());

        ArgumentCaptor<Asset> saved = ArgumentCaptor.forClass(Asset.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getId()).isNull();
    }

    @Test
    void createRejectsBlankTag() throws Exception {
        mockMvc.perform(post("/api/assets")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"assetTag": ""}
                    """))
            .andExpect(status().isBadRequest());

        verify(repository, never()).save(any());
    }

    @Test
    void createReturnsConflictForDuplicateTag() throws Exception {
        when(repository.save(any(Asset.class)))
            .thenThrow(new DataIntegrityViolationException("duplicate key"));

        mockMvc.perform(post("/api/assets")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"assetTag": "LAPTOP-01"}
                    """))
            .andExpect(status().isConflict());
    }

    @Test
    void deleteReturnsNotFoundForMissingAsset() throws Exception {
        when(repository.existsById(999L)).thenReturn(false);

        mockMvc.perform(delete("/api/assets/999"))
            .andExpect(status().isNotFound());

        verify(repository, never()).deleteById(any());
    }

    @Test
    void deleteReturnsNoContentForExistingAsset() throws Exception {
        when(repository.existsById(1L)).thenReturn(true);

        mockMvc.perform(delete("/api/assets/1"))
            .andExpect(status().isNoContent());

        verify(repository).deleteById(1L);
    }

    @Test
    void createSavesAssetForKnownEmployee() throws Exception {
        when(employeeClient.exists(1L)).thenReturn(true);
        when(repository.save(any(Asset.class))).thenAnswer(call -> call.getArgument(0));

        mockMvc.perform(post("/api/assets")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"assetTag": "LAPTOP-20", "employeeId": 1}
                    """))
            .andExpect(status().isOk());

        verify(repository).save(any(Asset.class));
    }

    @Test
    void createRejectsUnknownEmployee() throws Exception {
        when(employeeClient.exists(999L)).thenReturn(false);

        mockMvc.perform(post("/api/assets")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"assetTag": "LAPTOP-21", "employeeId": 999}
                    """))
            .andExpect(status().isBadRequest());

        verify(repository, never()).save(any());
    }

    @Test
    void createReturnsServiceUnavailableWhenEmployeesDown() throws Exception {
        when(employeeClient.exists(1L)).thenThrow(new ResourceAccessException("Connection refused"));

        mockMvc.perform(post("/api/assets")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"assetTag": "LAPTOP-22", "employeeId": 1}
                    """))
            .andExpect(status().isServiceUnavailable());

        verify(repository, never()).save(any());
    }
}