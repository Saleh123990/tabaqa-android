# The engine only wants MD5: stubs/md5/openssl/md5.h
if(NOT TARGET OpenSSL::Crypto)
    add_library(OpenSSL::Crypto INTERFACE IMPORTED)
    set_target_properties(OpenSSL::Crypto PROPERTIES INTERFACE_INCLUDE_DIRECTORIES ${CMAKE_CURRENT_LIST_DIR}/../stubs/md5)
endif()
set(OpenSSL_FOUND TRUE)
set(OPENSSL_FOUND TRUE)
