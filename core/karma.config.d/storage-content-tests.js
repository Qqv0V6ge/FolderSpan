config.client = config.client || {};
if (process.env.FOLDERSPAN_STORAGE_CONTENT_TEST_URL) {
    config.client.storageContentTestUrl = process.env.FOLDERSPAN_STORAGE_CONTENT_TEST_URL;
}
