// devserver 在电脑上单独跑红果桥接，方便不装车机就核对接口。
package main

import (
	"fmt"
	"os"

	"douyin/server"
)

func main() {
	port, token, err := server.Start(os.Args[1], "")
	if err != nil {
		panic(err)
	}
	fmt.Println(port, token)
	select {}
}
