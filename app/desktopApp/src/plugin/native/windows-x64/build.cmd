@echo off
setlocal
call "%FOLDERSPAN_NUCLEUS_VCVARS%"
if errorlevel 1 exit /b 1
echo VCToolsVersion=%VCToolsVersion%
echo WindowsSDKVersion=%WindowsSDKVersion%
cl /Bv /LD /O2 /Oi /GR- /EHsc /std:c++17 /nologo /MT /W4 /permissive- /Zc:__cplusplus /Zc:preprocessor /wd4245 /wd4505 /DWIN32_LEAN_AND_MEAN /DNOMINMAX /D_UNICODE /DUNICODE /I"%FOLDERSPAN_NUCLEUS_JDK%\include" /I"%FOLDERSPAN_NUCLEUS_JDK%\include\win32" media-engine\src\main\native\windows\mediaplayer_windows.cpp /Fe:nucleus_mediaplayer.dll /link /Brepro /INCREMENTAL:NO mfplat.lib mfuuid.lib mfreadwrite.lib ole32.lib oleaut32.lib d3d11.lib dxgi.lib
exit /b %errorlevel%
