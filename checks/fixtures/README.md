# Reader fixtures

These are small, lossless HUD crops from the supplied five-run recording. The gameplay area is 1280 by 576 pixels starting at row 72 of the recording. The score strips occupy x 410 through 689 and y 172 through 215 in the complete video. Frame indices start at zero.

| File | Frame | Clock |
| --- | --- | --- |
| 29447.png | 2579 | 0:00 |
| 24512.png | 5293 | 0:00 |
| 23205.png | 8003 | 0:00 |
| 21112.png | 10715 | 0:00 |
| 13132.png | 13435 | 0:00 |
| 16584.png | 4803 | 0:20 |

The synthetic216584.png parser fixture prepends a 2 from frame 2371 to the 16,584 example. The size1000.png and size1001.png fixtures use the size label from frames 5276 and 5288, rescaled to the reader input dimensions. Tests are outside the APK. Training examples and checks come from the same recording and do not establish accuracy on another device.
