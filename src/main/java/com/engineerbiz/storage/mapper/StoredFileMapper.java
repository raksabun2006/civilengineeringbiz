package com.engineerbiz.storage.mapper;

import com.engineerbiz.storage.dto.FileAccessLogResponse;
import com.engineerbiz.storage.dto.StoredFileResponse;
import com.engineerbiz.storage.entity.FileAccessLog;
import com.engineerbiz.storage.entity.StoredFile;
import org.mapstruct.Mapper;

import java.util.List;

@Mapper(componentModel = "spring")
public interface StoredFileMapper {

    StoredFileResponse toResponse(StoredFile file);

    List<StoredFileResponse> toResponseList(List<StoredFile> files);

    FileAccessLogResponse toAccessLogResponse(FileAccessLog log);
}
