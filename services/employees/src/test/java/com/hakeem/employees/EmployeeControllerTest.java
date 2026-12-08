package com.hakeem.employees;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(EmployeeController.class)
class EmployeeControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EmployeeRepository repository;

    @Test
    void getOneReturnsEmployee() throws Exception {
        Employee jordan = new Employee();
        jordan.setId(1L);
        jordan.setName("Jordan Rivera");
        when(repository.findById(1L)).thenReturn(Optional.of(jordan));

        mockMvc.perform(get("/api/employees/1"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("Jordan Rivera"));
    }

    @Test
    void getOneReturnsNotFoundForMissingEmployee() throws Exception {
        when(repository.findById(999L)).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/employees/999"))
            .andExpect(status().isNotFound());
    }

    @Test
    void createIgnoresClientSuppliedId() throws Exception {
        when(repository.save(any(Employee.class))).thenAnswer(call -> call.getArgument(0));

        mockMvc.perform(post("/api/employees")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"id": 1, "name": "Sam Taylor"}
                    """))
            .andExpect(status().isOk());

        ArgumentCaptor<Employee> saved = ArgumentCaptor.forClass(Employee.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getId()).isNull();
    }

    @Test
    void createRejectsBlankName() throws Exception {
        mockMvc.perform(post("/api/employees")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name": ""}
                    """))
            .andExpect(status().isBadRequest());

        verify(repository, never()).save(any());
    }

    @Test
    void deleteReturnsNotFoundForMissingEmployee() throws Exception {
        when(repository.existsById(999L)).thenReturn(false);

        mockMvc.perform(delete("/api/employees/999"))
            .andExpect(status().isNotFound());

        verify(repository, never()).deleteById(any());
    }
}